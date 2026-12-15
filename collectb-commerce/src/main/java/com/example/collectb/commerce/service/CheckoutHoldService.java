package com.example.collectb.commerce.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.commerce.entity.PurchaseOrder;
import com.example.collectb.commerce.model.OrderStatus;
import com.example.collectb.commerce.repository.PurchaseOrderRepository;

/**
 * Checkout holds (PK-21): reserving a pack for a buyer for a limited time, and giving it back. Internal, with no
 * end-user authorization: the purchase flow (PK-31) must take the buyer from the token, never from a request body.
 *
 * <p>Lock order everywhere: the order, then the pack, then serials.
 */
@Service
public class CheckoutHoldService {

	private static final Logger log = LoggerFactory.getLogger(CheckoutHoldService.class);
	private static final int MAX_KEY_LENGTH = 100;
	private static final int SWEEP_BATCH = 100;
	private static final List<OrderStatus> OPEN = List.of(OrderStatus.HELD, OrderStatus.PAYMENT_PENDING);
	private static final List<OrderStatus> UNPAID = List.of(OrderStatus.HELD, OrderStatus.PAYMENT_PENDING,
			OrderStatus.EXPIRED, OrderStatus.FAILED, OrderStatus.CANCELLED);
	/** What counts against a pack's purchase limit: bought or being bought. A released or refunded order does not. */
	private static final List<OrderStatus> BUYING = List.of(OrderStatus.HELD, OrderStatus.PAYMENT_PENDING,
			OrderStatus.PAID, OrderStatus.FULFILLED, OrderStatus.REFUND_PENDING);

	/** `replayed` means the key had already been used and nothing new was reserved. */
	public record HoldResult(HoldOrder order, boolean replayed) {
	}

	@PersistenceContext
	private EntityManager em;

	private final PurchaseOrderRepository orders;
	private final PackOfferPort offers;
	private final PackInventoryPort inventory;
	private final CheckoutTermsPort terms;
	private final CheckoutBuyerPolicy buyers;
	private final TransactionTemplate transactions;
	private final int maxActivePerBuyer;
	private final int maxUnpaidPerDay;
	private final int defaultMaxPerCollector;

	public CheckoutHoldService(PurchaseOrderRepository orders, PackOfferPort offers, PackInventoryPort inventory,
			CheckoutTermsPort terms, CheckoutBuyerPolicy buyers, TransactionTemplate transactions,
			@Value("${collectb.commerce.hold.max-active-per-buyer:3}") int maxActivePerBuyer,
			@Value("${collectb.commerce.hold.max-unpaid-per-day:10}") int maxUnpaidPerDay,
			@Value("${collectb.commerce.purchase.max-per-collector:10}") int defaultMaxPerCollector) {
		this.orders = orders;
		this.offers = offers;
		this.inventory = inventory;
		this.terms = terms;
		this.buyers = buyers;
		this.transactions = transactions;
		this.maxActivePerBuyer = maxActivePerBuyer;
		this.maxUnpaidPerDay = maxUnpaidPerDay;
		this.defaultMaxPerCollector = defaultMaxPerCollector;
	}

	/**
	 * Holds one pack. Repeating a key returns the order it made, whatever has happened to it since; a failed attempt
	 * stores nothing, so its key can be tried again.
	 */
	@Transactional
	public HoldResult hold(UUID buyerCollectorId, UUID packDefinitionId, String idempotencyKey) {
		String key = idempotencyKey == null ? "" : idempotencyKey.strip();
		if (key.isEmpty() || key.length() > MAX_KEY_LENGTH) {
			throw new IllegalArgumentException("idempotency key must be 1 to " + MAX_KEY_LENGTH + " characters");
		}
		lockBuyer(buyerCollectorId);
		var earlier = orders.findByBuyerCollectorIdAndIdempotencyKey(buyerCollectorId, key);
		if (earlier.isPresent()) {
			if (!earlier.get().getPackDefinitionId().equals(packDefinitionId)) {
				throw new CheckoutIdempotencyConflictException();
			}
			return new HoldResult(HoldOrder.of(earlier.get()), true);
		}
		buyers.requireEligible(buyerCollectorId);
		Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
		// an expired hold counts until it is swept, because its serials are reserved until then
		if (orders.countByBuyerCollectorIdAndStatusIn(buyerCollectorId, OPEN) >= maxActivePerBuyer) {
			throw new HoldLimitExceededException(maxActivePerBuyer);
		}
		// holding and giving up again and again would keep stock away from buyers and use up counter serials
		if (orders.countByBuyerCollectorIdAndStatusInAndCreatedAtAfter(buyerCollectorId, UNPAID,
				now.minus(1, ChronoUnit.DAYS)) >= maxUnpaidPerDay) {
			throw new HoldRateLimitExceededException(maxUnpaidPerDay);
		}
		PackOfferPort.Offer offer = offers.lockOffer(packDefinitionId);
		// exact under concurrency: the buyer's checkouts run one at a time
		int limit = offer.maxPerCollector() == null ? defaultMaxPerCollector : offer.maxPerCollector();
		if (orders.countByBuyerCollectorIdAndPackDefinitionIdAndStatusIn(buyerCollectorId, packDefinitionId,
				BUYING) >= limit) {
			throw new PurchaseLimitExceededException(limit);
		}
		CheckoutTermsPort.Terms agreed = terms.termsAt(offer.brandId(), now);
		UUID orderId = UUID.randomUUID();
		UUID packId = inventory.hold(orderId, buyerCollectorId, packDefinitionId, offer.brandId(), offer.slots(),
				offer.pools());
		PurchaseOrder order = orders.saveAndFlush(new PurchaseOrder(orderId, buyerCollectorId, key, packDefinitionId,
				offer.brandId(), packId, offer.priceMinor(), offer.currency(), agreed.termsId(),
				agreed.platformFeeBps(), now, now.plus(agreed.holdMinutes(), ChronoUnit.MINUTES)));
		log.info("Held pack orderId={} packDefinitionId={} expiresAt={}", order.getOrderId(), packDefinitionId,
				order.getExpiresAt());
		return new HoldResult(HoldOrder.of(order), false);
	}

	/**
	 * The buyer's own order.
	 *
	 * @throws OrderNotFoundException there is none, or it is someone else's
	 */
	@Transactional(readOnly = true)
	public HoldOrder get(UUID orderId, UUID buyerCollectorId) {
		return orders.findById(orderId).filter(found -> found.getBuyerCollectorId().equals(buyerCollectorId))
				.map(HoldOrder::of).orElseThrow(() -> new OrderNotFoundException(orderId));
	}

	/** The buyer gives the hold up. */
	@Transactional
	public HoldOrder cancel(UUID orderId, UUID buyerCollectorId) {
		PurchaseOrder order = orders.lockById(orderId)
				.filter(found -> found.getBuyerCollectorId().equals(buyerCollectorId))
				.orElseThrow(() -> new OrderNotFoundException(orderId));
		// money is on its way or has arrived; an order that already ended is returned as it is
		if (order.getStatus().isOpen() ? order.getCaptureRequestedAt() != null : !order.getStatus().isReleased()) {
			throw new OrderNotCancellableException(orderId);
		}
		return release(order, OrderStatus.CANCELLED);
	}

	/** Payment failed definitively. */
	@Transactional
	public HoldOrder fail(UUID orderId) {
		PurchaseOrder order = orders.lockById(orderId).orElseThrow(() -> new OrderNotFoundException(orderId));
		return release(order, OrderStatus.FAILED);
	}

	/** The hold ran out before payment could be taken. */
	@Transactional
	public HoldOrder expire(UUID orderId) {
		PurchaseOrder order = orders.lockById(orderId).orElseThrow(() -> new OrderNotFoundException(orderId));
		return release(order, OrderStatus.EXPIRED);
	}

	/** Releases holds that ran out, each in its own transaction so one bad order does not stop the rest. */
	public void releaseExpired(Instant now) {
		for (UUID orderId : orders.findExpiredIds(now, Limit.of(SWEEP_BATCH))) {
			try {
				transactions.executeWithoutResult(status -> orders.lockByIdIfFree(orderId)
						.filter(order -> order.getStatus().isOpen() && order.getCaptureRequestedAt() == null
								&& !order.getExpiresAt().isAfter(now))
						.ifPresent(order -> release(order, OrderStatus.EXPIRED)));
			}
			catch (RuntimeException ex) {
				log.error("Could not expire hold orderId={}", orderId, ex);
			}
		}
	}

	/** Repeating any release of an order that already ended returns it unchanged. */
	private HoldOrder release(PurchaseOrder order, OrderStatus outcome) {
		if (!order.getStatus().isReleased()) {
			order.end(outcome);
			orders.flush();
			inventory.release(order.getPackId());
			log.info("Released hold orderId={} outcome={}", order.getOrderId(), outcome);
		}
		return HoldOrder.of(order);
	}

	/** One checkout at a time per buyer, so a repeated key is seen and the hold limit is exact. */
	private void lockBuyer(UUID buyerCollectorId) {
		em.createNativeQuery("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:buyer, 0))")
				.setParameter("buyer", "checkout:" + buyerCollectorId).getSingleResult();
	}
}
