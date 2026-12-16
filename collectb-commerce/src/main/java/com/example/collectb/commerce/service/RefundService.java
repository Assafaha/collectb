package com.example.collectb.commerce.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.commerce.entity.PaymentAttempt;
import com.example.collectb.commerce.entity.PurchaseOrder;
import com.example.collectb.commerce.model.AttemptStatus;
import com.example.collectb.commerce.model.OrderStatus;
import com.example.collectb.commerce.model.PackRefundRequested;
import com.example.collectb.commerce.repository.PaymentAttemptRepository;
import com.example.collectb.commerce.repository.PurchaseOrderRepository;
import com.example.collectb.outbox.model.EventType;
import com.example.collectb.outbox.service.OutboxWriter;

/**
 * The refund safeguard (PK-35, PK-05): an administrator takes back a sealed pack the buyer still holds. The pack is
 * voided first, in the ledger; the money goes back afterwards and the order is REFUNDED once the provider says so
 * ({@link PurchaseService} finishes it, also after a crash). One refund per pack, so a repeat returns the first.
 */
@Service
public class RefundService {

	static final EventType REFUND_REQUESTED = new EventType("pack.refund-requested", 1);

	private static final Logger log = LoggerFactory.getLogger(RefundService.class);

	@PersistenceContext
	private EntityManager em;

	private final PurchaseOrderRepository orders;
	private final PaymentAttemptRepository attempts;
	private final PurchaseService purchases;
	private final PackInventoryPort inventory;
	private final OutboxWriter outbox;
	private final TransactionTemplate tx;

	public RefundService(PurchaseOrderRepository orders, PaymentAttemptRepository attempts, PurchaseService purchases,
			PackInventoryPort inventory, OutboxWriter outbox, TransactionTemplate tx) {
		this.orders = orders;
		this.attempts = attempts;
		this.purchases = purchases;
		this.inventory = inventory;
		this.outbox = outbox;
		this.tx = tx;
	}

	/**
	 * @param adminUserId the authenticated administrator, recorded with the reason
	 * @param reason      not blank, at most 500 characters
	 * @throws OrderNotFoundException    no sale of this pack
	 * @throws PackNotRefundableException it was opened or transferred, or cannot be taken back now
	 */
	@PreAuthorize("hasAuthority('PACK_SALE:REFUND') and @refundStepUpPolicy.hasRecentStepUp(authentication)")
	public PackRefund refund(UUID packId, UUID adminUserId, String reason) {
		UUID orderId;
		try {
			orderId = tx.execute(status -> record(packId, adminUserId, reason));
		}
		catch (PackNotRefundableException | OrderNotFoundException ex) {
			// pack_refund records only what happened; the typed reason stays out of the log
			log.warn("Refund refused packId={} by={} cause={}", packId, adminUserId, ex.getClass().getSimpleName());
			throw ex;
		}
		// after the commit, so the provider is asked outside any transaction; recovery repeats it if this fails
		purchases.tryAdvance(orderId);
		return tx.execute(status -> find(packId, orders.findById(orderId).orElseThrow()));
	}

	private UUID record(UUID packId, UUID adminUserId, String reason) {
		UUID orderId = orders.findIdByPackId(packId).orElseThrow(() -> new OrderNotFoundException(packId));
		PurchaseOrder order = orders.lockById(orderId).orElseThrow();
		// before the state check: a repeat finds the order already refunding
		if (find(packId, order) != null) {
			log.info("Refund repeated orderId={} by={}", orderId, adminUserId);
			return orderId;
		}
		if (order.getStatus() != OrderStatus.FULFILLED) {
			throw new PackNotRefundableException("Only a completed purchase can be refunded");
		}
		PaymentAttempt attempt = attempts.lockById(
				attempts.findByTransactionId(order.getTransactionId()).orElseThrow().getAttemptId()).orElseThrow();
		// REFUNDED: the provider already returned the money, and only the cards are left to take back
		boolean returned = attempt.getStatus() == AttemptStatus.REFUNDED;
		if (!returned && attempt.getStatus() != AttemptStatus.CAPTURED) {
			throw new PackNotRefundableException("There is no captured payment to refund");
		}
		inventory.voidForRefund(packId, order.getBuyerCollectorId());
		UUID refundId = UUID.randomUUID();
		em.createNativeQuery("""
				INSERT INTO pack_refund (refund_id, pack_id, order_id, requested_by_user_id, reason, requested_at)
				VALUES (:id, :p, :o, :u, :r, :at)
				""").setParameter("id", refundId).setParameter("p", packId).setParameter("o", orderId)
				.setParameter("u", adminUserId).setParameter("r", reason)
				.setParameter("at", Instant.now().truncatedTo(ChronoUnit.MICROS)).executeUpdate();
		order.refundRequested();
		if (returned) {
			order.refunded();
		}
		outbox.append(REFUND_REQUESTED, packId, new PackRefundRequested(orderId, packId, refundId));
		log.info("Refund requested orderId={} refundId={} by={}", orderId, refundId, adminUserId);
		return orderId;
	}

	private PackRefund find(UUID packId, PurchaseOrder order) {
		List<?> rows = em.createNativeQuery("SELECT refund_id, requested_at FROM pack_refund WHERE pack_id = :p")
				.setParameter("p", packId).getResultList();
		return rows.stream().map(Object[].class::cast)
				.map(row -> new PackRefund((UUID) row[0], packId, order.getOrderId(), order.getStatus(),
						instant(row[1])))
				.findFirst().orElse(null);
	}

	private static Instant instant(Object value) {
		if (value instanceof Instant instant) {
			return instant;
		}
		if (value instanceof java.time.OffsetDateTime time) {
			return time.toInstant();
		}
		return ((java.sql.Timestamp) value).toInstant();
	}
}
