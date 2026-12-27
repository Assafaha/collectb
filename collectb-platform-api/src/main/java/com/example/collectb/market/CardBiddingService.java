package com.example.collectb.market;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.adc.service.CardNotFoundException;
import com.example.collectb.adc.service.CardNotMovableException;
import com.example.collectb.adc.service.CardReservationService;
import com.example.collectb.adc.service.CardReservationService.Purpose;
import com.example.collectb.adc.service.SellableCardService;
import com.example.collectb.adc.service.SellableCardService.SellableCard;
import com.example.collectb.brand.service.ActiveBrandDirectory;
import com.example.collectb.catalog.service.PublishedCatalogService;
import com.example.collectb.collector.service.CollectorService;
import com.example.collectb.commerce.model.TradeOrder;
import com.example.collectb.commerce.service.BuyerNotEligibleException;
import com.example.collectb.commerce.service.CheckoutBuyerPolicy;
import com.example.collectb.commerce.service.NewTrade;
import com.example.collectb.commerce.service.SaleCharge;
import com.example.collectb.commerce.service.SoldPackQueryService;
import com.example.collectb.commerce.service.TradeService;
import com.example.collectb.market.model.Bid;
import com.example.collectb.market.model.BidAnswer;
import com.example.collectb.market.service.BidService;
import com.example.collectb.outbox.model.EventType;
import com.example.collectb.outbox.service.OutboxWriter;

/**
 * Bids for single cards (TR-09), composed from the Market, Catalog, ADC, Collector and Commerce contexts. Nothing here
 * may tell a buyer whether anyone owns the card, or an owner that a sealed pack holds it: what a collector sees is
 * worked out from the cards they can sell at that moment. Buyers and sellers pass the same account, age and place
 * checks.
 */
@Service
public class CardBiddingService {

	static final EventType BID_OPENED = new EventType("bid.opened", 1);
	static final long MIN_PRICE = 1_00;
	static final long MAX_PRICE = 10_000_00;
	private static final Set<Integer> OPEN_DAYS = Set.of(7, 14, 30);

	private final CollectorService collectors;
	private final CheckoutBuyerPolicy traders;
	private final PublishedCatalogService catalog;
	private final ActiveBrandDirectory brands;
	private final SellableCardService sellable;
	private final CardReservationService cards;
	private final SoldPackQueryService sales;
	private final SaleCharge charge;
	private final BidService bids;
	private final TradeService trades;
	private final OutboxWriter outbox;

	public CardBiddingService(CollectorService collectors, CheckoutBuyerPolicy traders, PublishedCatalogService catalog,
			ActiveBrandDirectory brands, SellableCardService sellable, CardReservationService cards,
			SoldPackQueryService sales, SaleCharge charge, BidService bids, TradeService trades,
			OutboxWriter outbox) {
		this.collectors = collectors;
		this.traders = traders;
		this.catalog = catalog;
		this.brands = brands;
		this.sellable = sellable;
		this.cards = cards;
		this.sales = sales;
		this.charge = charge;
		this.bids = bids;
		this.trades = trades;
		this.outbox = outbox;
	}

	/**
	 * Bids for a card of the public catalog. The answer is the same whoever owns copies, if anyone.
	 *
	 * @param idempotencyKey not blank, at most 100 characters; a repeat returns the first bid
	 */
	@Transactional
	public Bid place(UUID userId, UUID templateId, long priceMinor, int openDays, String idempotencyKey) {
		UUID buyer = trader(userId);
		requirePrice(priceMinor);
		if (!OPEN_DAYS.contains(openDays)) {
			throw MarketException.invalid("A bid stays open for 7, 14 or 30 days.");
		}
		Duration openFor = Duration.ofDays(openDays);
		Optional<Bid> made = bids.claimKey(buyer, idempotencyKey);
		if (made.isPresent()) {
			Bid bid = made.get();
			if (!bid.templateId().equals(templateId) || bid.priceMinor() != priceMinor
					|| !Duration.between(bid.createdAt(), bid.expiresAt()).equals(openFor)) {
				throw MarketException.keyConflict();
			}
			return bid;
		}
		catalog.template(templateId).filter(template -> brands.find(template.brandId()).isPresent())
				.orElseThrow(MarketException::unknownCard);
		Bid bid = bids.open(buyer, templateId, priceMinor, openFor, idempotencyKey);
		outbox.append(BID_OPENED, bid.bidId(), new BidOpened(bid.bidId()));
		return bid;
	}

	/** Allowed whatever became of the account. A repeat returns the withdrawn bid. */
	@Transactional
	public Bid withdraw(UUID userId, UUID bidId) {
		Bid bid = lockOwn(collector(userId), bidId);
		return switch (bid.status()) {
			case OPEN -> bids.withdraw(bidId);
			case WITHDRAWN -> bid;
			default -> throw MarketException.bidClosed();
		};
	}

	public record BidWithAnswers(Bid bid, List<BidAnswer> answers) {
	}

	/** The user's own bids, each with the answers that still hold. */
	@Transactional(readOnly = true)
	public List<BidWithAnswers> bidsOf(UUID userId) {
		return withAnswers(bids.ofBuyer(collector(userId)));
	}

	@Transactional(readOnly = true)
	public BidWithAnswers withAnswers(Bid bid) {
		return withAnswers(List.of(bid)).get(0);
	}

	private List<BidWithAnswers> withAnswers(List<Bid> found) {
		Map<UUID, List<BidAnswer>> answers = holding(
				bids.answersTo(found.stream().filter(CardBiddingService::isRunning).map(Bid::bidId).toList())).stream()
				.collect(Collectors.groupingBy(BidAnswer::bidId));
		return found.stream().map(bid -> new BidWithAnswers(bid, answers.getOrDefault(bid.bidId(), List.of()).stream()
				.filter(answer -> bid.status() == Bid.Status.OPEN || answer.status() == BidAnswer.Status.CHOSEN).toList()))
				.toList();
	}

	private static boolean isRunning(Bid bid) {
		return bid.status() == Bid.Status.OPEN || bid.status() == Bid.Status.CONFIRMED
				|| bid.status() == Bid.Status.COMPLETED;
	}

	/** Leaves out answers whose card its seller can no longer sell, without saying so to the buyer. */
	private List<BidAnswer> holding(Collection<BidAnswer> answers) {
		Map<UUID, SellableCard> free = sellableAmong(answers.stream().map(BidAnswer::adcId).distinct().toList());
		return answers.stream().filter(answer -> answer.status() == BidAnswer.Status.CHOSEN || holds(answer, free))
				.toList();
	}

	private List<SellableCard> sellableOf(UUID owner) {
		return paidFor(sellable.heldBy(owner));
	}

	private Map<UUID, SellableCard> sellableAmong(Collection<UUID> adcIds) {
		return paidFor(sellable.among(adcIds).values()).stream()
				.collect(Collectors.toMap(SellableCard::adcId, Function.identity()));
	}

	/** Leaves out cards whose pack was refunded: they stay where they are. */
	private List<SellableCard> paidFor(Collection<SellableCard> found) {
		Set<UUID> paid = sales.paidAmong(found.stream().map(SellableCard::packId).filter(Objects::nonNull).distinct().toList());
		return found.stream().filter(card -> card.packId() == null || paid.contains(card.packId())).toList();
	}

	/** A card sold and bought back is held anew: an answer from before does not count. */
	private static boolean holds(BidAnswer answer, Map<UUID, SellableCard> free) {
		SellableCard card = free.get(answer.adcId());
		return card != null && card.ownerCollectorId().equals(answer.sellerCollectorId())
				&& !card.heldSince().isAfter(answer.createdAt());
	}

	/** @param cards those of the owner's cards that the bid could be answered with */
	public record IncomingBid(Bid bid, List<SellableCard> cards) {
	}

	/** @param available false while the card cannot be sold, for example because it is offered to someone as a gift */
	public record OwnAnswer(BidAnswer answer, boolean available, boolean sold) {
	}

	public record Inbox(List<IncomingBid> bids, List<OwnAnswer> answers) {
	}

	/** Bids for cards the user can sell now, and the answers they gave. */
	@Transactional(readOnly = true)
	public Inbox inboxOf(UUID userId) {
		UUID seller = collector(userId);
		Map<UUID, List<SellableCard>> held = sellableOf(seller).stream()
				.collect(Collectors.groupingBy(SellableCard::templateId));
		List<OwnAnswer> answers = own(bids.answersBy(seller));
		List<UUID> gone = answers.stream()
				.filter(own -> own.answer().status() == BidAnswer.Status.OFFERED && !own.available())
				.map(own -> own.answer().answerId()).toList();
		return new Inbox(
				bids.waitingFor(seller, held.keySet(), gone).stream()
						.map(bid -> new IncomingBid(bid, held.get(bid.templateId()))).toList(),
				answers);
	}

	@Transactional(readOnly = true)
	public OwnAnswer own(BidAnswer answer) {
		return own(List.of(answer)).get(0);
	}

	private List<OwnAnswer> own(List<BidAnswer> answers) {
		Map<UUID, SellableCard> free = sellableAmong(answers.stream()
				.filter(answer -> answer.status() == BidAnswer.Status.OFFERED).map(BidAnswer::adcId).distinct().toList());
		Set<UUID> sold = bids.completedAmong(answers.stream()
				.filter(answer -> answer.status() == BidAnswer.Status.CHOSEN).map(BidAnswer::bidId).toList());
		return answers.stream().map(answer -> new OwnAnswer(answer, holds(answer, free),
				answer.status() == BidAnswer.Status.CHOSEN && sold.contains(answer.bidId()))).toList();
	}

	/**
	 * Offers one exact card to the bidder. The same request again returns the standing answer.
	 *
	 * @param expectedProceedsMinor what the seller was shown they would receive; anything else is refused
	 * @throws CardNotFoundException not a copy of this card that the user holds outside a sealed pack
	 */
	@Transactional
	public OwnAnswer answer(UUID userId, UUID bidId, UUID adcId, long priceMinor, long expectedProceedsMinor) {
		UUID seller = trader(userId);
		requirePrice(priceMinor);
		Bid bid = bids.lock(bidId).filter(found -> !found.buyerCollectorId().equals(seller))
				.orElseThrow(MarketException::bidNotFound);
		// before the bid's state is told: only someone who can sell this very card learns that the bid exists
		Optional<UUID> packId = cards.requireHeld(adcId, seller);
		SellableCard card = Optional.ofNullable(sellable.among(List.of(adcId)).get(adcId))
				.orElseThrow(CardNotMovableException::busy);
		if (!card.templateId().equals(bid.templateId())) {
			throw new CardNotFoundException();
		}
		requirePaidFor(packId);
		Optional<BidAnswer> standing = bids.standingAnswer(bidId, seller);
		if (standing.isPresent() && standing.get().status() == BidAnswer.Status.OFFERED && !own(standing.get()).available()) {
			// its card was sold elsewhere or promised to someone: this one takes its place
			bids.withdrawAnswer(standing.get().answerId());
		}
		else if (standing.isPresent()) {
			if (standing.get().adcId().equals(adcId) && standing.get().priceMinor() == priceMinor) {
				return own(standing.get());
			}
			throw MarketException.answeredAlready();
		}
		if (bid.status() != Bid.Status.OPEN) {
			throw MarketException.bidClosed();
		}
		if (priceMinor < bid.priceMinor()) {
			throw MarketException.invalid("Your price cannot be lower than the bid.");
		}
		long chargeMinor = charge.on(priceMinor);
		if (priceMinor - chargeMinor != expectedProceedsMinor) {
			throw MarketException.chargeChanged();
		}
		return own(bids.answer(bidId, seller, adcId, card.serial(), priceMinor, chargeMinor));
	}

	/** The seller takes an answer back, until the buyer chooses it. */
	@Transactional
	public OwnAnswer withdrawAnswer(UUID userId, UUID answerId) {
		UUID seller = collector(userId);
		BidAnswer found = bids.findAnswer(answerId).filter(answer -> answer.sellerCollectorId().equals(seller))
				.orElseThrow(MarketException::answerNotFound);
		bids.lock(found.bidId());
		BidAnswer answer = bids.findAnswer(answerId).orElseThrow();
		return own(switch (answer.status()) {
			case OFFERED -> bids.withdrawAnswer(answerId);
			case WITHDRAWN -> answer;
			case CHOSEN -> throw MarketException.beingBought();
			case CLOSED -> throw MarketException.bidClosed();
		});
	}

	/**
	 * The buyer takes one answer: both sides now agree on the card and the price. The card is reserved for them while
	 * they pay. Repeating it returns the same trade while that one stands.
	 */
	@Transactional
	public TradeOrder confirm(UUID userId, UUID bidId, UUID answerId) {
		UUID buyer = trader(userId);
		Bid bid = lockOwn(buyer, bidId);
		BidAnswer answer = bids.findAnswer(answerId).filter(found -> found.bidId().equals(bidId))
				.orElseThrow(MarketException::answerNotFound);
		if (bid.status() == Bid.Status.CONFIRMED && answer.status() == BidAnswer.Status.CHOSEN) {
			return trades.get(bid.tradeId(), buyer);
		}
		if (bid.status() != Bid.Status.OPEN) {
			throw MarketException.bidClosed();
		}
		UUID seller = answer.sellerCollectorId();
		if (answer.status() != BidAnswer.Status.OFFERED || holding(List.of(answer)).isEmpty() || !mayTrade(seller)) {
			throw MarketException.answerGone();
		}
		try {
			requirePaidFor(cards.requireHeld(answer.adcId(), seller));
			UUID tradeId = UUID.randomUUID();
			// first, so that of two buyers the slower one waits here and finds the card taken
			cards.reserve(answer.adcId(), seller, Purpose.SALE, tradeId);
			TradeOrder trade = trades.open(new NewTrade(tradeId, answerId, buyer, seller, answer.adcId(),
					answer.priceMinor(), answer.chargeMinor(), answer.currency()));
			bids.confirm(bidId, answerId, tradeId);
			return trade;
		}
		catch (CardNotFoundException | CardNotMovableException e) {
			// someone else was faster; which way is the seller's business
			throw MarketException.answerGone();
		}
	}

	private boolean mayTrade(UUID collectorId) {
		try {
			traders.requireEligible(collectorId);
			return true;
		}
		catch (BuyerNotEligibleException e) {
			return false;
		}
	}

	/** The owner does not want to see this bid. The buyer is not told. */
	@Transactional
	public void dismiss(UUID userId, UUID bidId) {
		UUID owner = collector(userId);
		inboxOf(userId).bids().stream().filter(bid -> bid.bid().bidId().equals(bidId)).findFirst()
				.orElseThrow(MarketException::bidNotFound);
		bids.dismiss(bidId, owner);
	}

	private Bid lockOwn(UUID buyer, UUID bidId) {
		return bids.lock(bidId).filter(bid -> bid.buyerCollectorId().equals(buyer))
				.orElseThrow(MarketException::bidNotFound);
	}

	/** A card whose pack was refunded stays where it is. */
	private void requirePaidFor(Optional<UUID> packId) {
		if (packId.isPresent() && sales.fulfilledSale(packId.get()).isEmpty()) {
			throw CardNotMovableException.held();
		}
	}

	private static void requirePrice(long priceMinor) {
		if (priceMinor < MIN_PRICE || priceMinor > MAX_PRICE) {
			throw MarketException.invalid("The price must be between $1 and $10,000.");
		}
	}

	private UUID collector(UUID userId) {
		return collectors.getByUserId(userId).getCollectorId();
	}

	/** Someone who may buy and sell now. */
	private UUID trader(UUID userId) {
		UUID collectorId = collector(userId);
		traders.requireEligible(collectorId);
		return collectorId;
	}
}
