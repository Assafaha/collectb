package com.example.collectb.cardtransfer;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.adc.service.CardGift;
import com.example.collectb.adc.service.CardGift.Status;
import com.example.collectb.adc.service.CardGiftService;
import com.example.collectb.adc.service.CardNotFoundException;
import com.example.collectb.adc.service.CardNotMovableException;
import com.example.collectb.adc.service.CardReservationService;
import com.example.collectb.adc.service.CardReservationService.Purpose;
import com.example.collectb.adc.service.CardTransfer;
import com.example.collectb.adc.service.CardTransferService;
import com.example.collectb.collector.service.CollectorCodeService;
import com.example.collectb.collector.service.CollectorEligibilityPolicy;
import com.example.collectb.collector.service.CollectorEligibilityResult;
import com.example.collectb.collector.service.CollectorEligibilityResult.Eligible;
import com.example.collectb.collector.service.CollectorService;
import com.example.collectb.commerce.service.SoldPackQueryService;
import com.example.collectb.outbox.model.EventType;
import com.example.collectb.outbox.service.OutboxWriter;

/**
 * Sending a card to another collector for free (TR-06), composed from the Collector, Commerce and ADC contexts. Lock
 * order: the offer, the sale of the card's pack, the pack, the card, its reservation, its open ownership row.
 */
@Service
public class CardGiftingService {

	static final EventType GIFT_OFFERED = new EventType("card.gift-offered", 1);
	static final EventType CARD_TRANSFERRED = new EventType("card.transferred", 1);

	private final CollectorEligibilityPolicy eligibility;
	private final CollectorService collectors;
	private final CollectorCodeService codes;
	private final SoldPackQueryService sales;
	private final CardReservationService cards;
	private final CardGiftService gifts;
	private final CardTransferService transfers;
	private final OutboxWriter outbox;

	public CardGiftingService(CollectorEligibilityPolicy eligibility, CollectorService collectors,
			CollectorCodeService codes, SoldPackQueryService sales, CardReservationService cards, CardGiftService gifts,
			CardTransferService transfers, OutboxWriter outbox) {
		this.eligibility = eligibility;
		this.collectors = collectors;
		this.codes = codes;
		this.sales = sales;
		this.cards = cards;
		this.gifts = gifts;
		this.transfers = transfers;
		this.outbox = outbox;
	}

	/**
	 * Offers the user's card to the collector whose code this is.
	 *
	 * @param idempotencyKey not blank, at most 100 characters; a repeat returns the first offer
	 */
	@Transactional
	public CardGift offer(UUID userId, UUID adcId, String recipientCode, String idempotencyKey) {
		UUID sender = requireEligible(userId);
		String code = CollectorCodeService.normalize(recipientCode);
		// before every other check: once accepted the sender no longer holds the card, and a repeat must still answer
		Optional<CardGiftService.Made> made = gifts.claimKey(sender, idempotencyKey);
		if (made.isPresent()) {
			if (!made.get().gift().adcId().equals(adcId) || !made.get().recipientCode().equals(code)) {
				throw GiftException.keyConflict();
			}
			return made.get().gift();
		}
		requirePaidFor(cards.requireHeld(adcId, sender));
		gifts.requireRoom(sender);
		UUID giftId = gifts.reserve(adcId, sender);
		// only now, so that only someone who can really give this card away learns anything about the code
		UUID recipient = codes.findCollector(code).orElseThrow(GiftException::recipient);
		if (recipient.equals(sender)) {
			throw GiftException.ownCode();
		}
		if (!isEligible(recipient)) {
			throw GiftException.recipient();
		}
		CardGift gift = gifts.address(giftId, adcId, sender, recipient, code, idempotencyKey);
		outbox.append(GIFT_OFFERED, giftId, new CardGiftOffered(giftId));
		return gift;
	}

	/** The recipient takes the card: ownership moves now, and the chain follows. A repeat returns the same offer. */
	@Transactional
	public CardGift accept(UUID userId, UUID giftId) {
		UUID recipient = requireEligible(userId);
		CardGift gift = lock(giftId, recipient, true);
		if (gift.status() == Status.ACCEPTED) {
			return gift;
		}
		requireOpen(gift);
		if (!isEligible(gift.fromCollectorId())) {
			throw GiftException.notReceivable();
		}
		CardTransfer transfer;
		try {
			requirePaidFor(cards.requireHeld(gift.adcId(), gift.fromCollectorId()));
			transfer = transfers.transfer(Purpose.GIFT, giftId, recipient);
		}
		catch (CardNotFoundException | CardNotMovableException e) {
			throw GiftException.notReceivable();
		}
		outbox.append(CARD_TRANSFERRED, gift.adcId(), new CardTransferred(gift.adcId(), transfer.transferId()));
		return gifts.end(giftId, Status.ACCEPTED);
	}

	@Transactional
	public CardGift decline(UUID userId, UUID giftId) {
		return close(giftId, requireEligible(userId), true, Status.DECLINED);
	}

	/** The sender takes the offer back. */
	@Transactional
	public CardGift cancel(UUID userId, UUID giftId) {
		return close(giftId, requireEligible(userId), false, Status.CANCELLED);
	}

	/** The user's offers, both ways. Readable while suspended, as the collection is. */
	@Transactional(readOnly = true)
	public Offers offersOf(UUID userId) {
		UUID collectorId = collectors.getByUserId(userId).getCollectorId();
		return new Offers(collectorId, gifts.of(collectorId));
	}

	public record Offers(UUID collectorId, List<CardGift> gifts) {
	}

	private CardGift close(UUID giftId, UUID collectorId, boolean asRecipient, Status status) {
		CardGift gift = lock(giftId, collectorId, asRecipient);
		if (gift.status() == status) {
			return gift;
		}
		requireOpen(gift);
		return gifts.end(giftId, status);
	}

	/** The same answer for an unknown offer and one that is not this collector's to answer. */
	private CardGift lock(UUID giftId, UUID collectorId, boolean asRecipient) {
		return gifts.lock(giftId)
				.filter(gift -> collectorId.equals(asRecipient ? gift.toCollectorId() : gift.fromCollectorId()))
				.orElseThrow(GiftException::notFound);
	}

	private static void requireOpen(CardGift gift) {
		if (gift.status() != Status.OFFERED) {
			throw GiftException.closed();
		}
	}

	/** A card whose pack was refunded stays where it is. */
	private void requirePaidFor(Optional<UUID> packId) {
		if (packId.isPresent() && sales.fulfilledSale(packId.get()).isEmpty()) {
			throw CardNotMovableException.held();
		}
	}

	private UUID requireEligible(UUID userId) {
		if (!(eligibility.evaluateByUserId(userId) instanceof Eligible collector)) {
			throw new AccessDeniedException("This account cannot send or receive cards");
		}
		return collector.collectorId();
	}

	private boolean isEligible(UUID collectorId) {
		CollectorEligibilityResult result = eligibility.evaluate(collectorId);
		return result instanceof Eligible;
	}
}
