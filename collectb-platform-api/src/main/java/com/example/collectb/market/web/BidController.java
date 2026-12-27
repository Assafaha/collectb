package com.example.collectb.market.web;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.adc.service.SellableCardService.SellableCard;
import com.example.collectb.catalog.service.TemplateSummary;
import com.example.collectb.catalog.service.TemplateSummaryService;
import com.example.collectb.collector.service.CollectorActor;
import com.example.collectb.commerce.service.SaleCharge;
import com.example.collectb.market.CardBiddingService;
import com.example.collectb.market.CardBiddingService.BidWithAnswers;
import com.example.collectb.market.CardBiddingService.IncomingBid;
import com.example.collectb.market.CardBiddingService.OwnAnswer;
import com.example.collectb.market.model.Bid;
import com.example.collectb.market.model.BidAnswer;
import com.example.collectb.web.RequestRateLimiter;

/**
 * Bids for single cards (TR-09), for the signed-in collector only. Neither side ever learns who the other one is, and a
 * buyer learns a card's serial number but not its id.
 */
@RestController
@ConditionalOnProperty(name = "collectb.market.enabled", havingValue = "true")
public class BidController {

	private static final String BIDS = "/api/v1/collectors/me/bids";
	private static final String INBOX = "/api/v1/collectors/me/bid-inbox";
	private static final int MAX_KEY_LENGTH = 100;

	/** What the collector sees of the card itself; names are missing when the template is gone. */
	public record CardFacts(UUID templateId, String name, String rarity, Integer editionSize) {

		static CardFacts of(UUID templateId, Map<UUID, TemplateSummary> names) {
			TemplateSummary template = names.get(templateId);
			return template == null ? new CardFacts(templateId, null, null, null)
					: new CardFacts(templateId, template.displayName(), template.rarity(), template.editionSize());
		}
	}

	public record PlaceBidRequest(UUID templateId, Long priceMinor, Integer openDays) {
	}

	public record AnswerResponse(UUID answerId, long serial, long priceMinor, BidAnswer.Status status) {
	}

	public record BidResponse(UUID bidId, CardFacts card, long priceMinor, String currency, Bid.Status status,
			UUID tradeId, Instant createdAt, Instant expiresAt, Instant endedAt, List<AnswerResponse> answers) {
	}

	public record BidListResponse(List<BidResponse> items) {
	}

	public record OwnCard(UUID adcId, long serial) {
	}

	public record IncomingBidResponse(UUID bidId, CardFacts card, long priceMinor, String currency, Instant expiresAt,
			List<OwnCard> cards) {
	}

	public enum OwnAnswerStatus {
		OFFERED, CHOSEN, SOLD, WITHDRAWN, CLOSED
	}

	public record OwnAnswerResponse(UUID answerId, UUID bidId, CardFacts card, long serial, long priceMinor,
			long chargeMinor, long proceedsMinor, String currency, OwnAnswerStatus status, boolean available,
			Instant createdAt, Instant endedAt) {
	}

	/** The charge is {@code priceMinor * chargeBps / 10000}, rounded half up, plus {@code chargeFixedMinor}. */
	public record InboxResponse(List<IncomingBidResponse> bids, List<OwnAnswerResponse> answers, int chargeBps,
			long chargeFixedMinor) {
	}

	public record AnswerRequest(UUID adcId, Long priceMinor, Long proceedsMinor) {
	}

	private final CardBiddingService bidding;
	private final TemplateSummaryService templates;
	private final SaleCharge charge;
	private final RequestRateLimiter limiter;

	public BidController(CardBiddingService bidding, TemplateSummaryService templates, SaleCharge charge,
			@Value("${collectb.market.requests-per-minute:20}") int requestsPerMinute) {
		this.bidding = bidding;
		this.templates = templates;
		this.charge = charge;
		this.limiter = new RequestRateLimiter(requestsPerMinute);
	}

	/** Safe to repeat with the same key: the first bid is returned. */
	@PostMapping(BIDS)
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public ResponseEntity<?> place(Authentication authentication,
			@RequestHeader("Idempotency-Key") String idempotencyKey, @RequestBody PlaceBidRequest request) {
		if (idempotencyKey.isBlank() || idempotencyKey.length() > MAX_KEY_LENGTH) {
			return ResponseEntity.badRequest().body("Idempotency-Key must be 1 to " + MAX_KEY_LENGTH + " characters");
		}
		if (request.templateId() == null || request.priceMinor() == null || request.openDays() == null) {
			return ResponseEntity.badRequest().body("templateId, priceMinor and openDays are required");
		}
		UUID userId = CollectorActor.userId(authentication);
		if (!limiter.allow(userId)) {
			return MarketErrors.tooMany();
		}
		return ResponseEntity.ok(one(bidding.withAnswers(bidding.place(userId, request.templateId(),
				request.priceMinor(), request.openDays(), idempotencyKey))));
	}

	@GetMapping(BIDS)
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:READ')")
	public BidListResponse mine(Authentication authentication) {
		List<BidWithAnswers> bids = bidding.bidsOf(CollectorActor.userId(authentication));
		Map<UUID, TemplateSummary> names = names(bids.stream().map(found -> found.bid().templateId()));
		return new BidListResponse(bids.stream().map(found -> response(found, names)).toList());
	}

	@PostMapping(BIDS + "/{bidId}/withdraw")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public BidResponse withdraw(Authentication authentication, @PathVariable UUID bidId) {
		return one(bidding.withAnswers(bidding.withdraw(CollectorActor.userId(authentication), bidId)));
	}

	@GetMapping(INBOX)
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:READ')")
	public InboxResponse inbox(Authentication authentication) {
		CardBiddingService.Inbox inbox = bidding.inboxOf(CollectorActor.userId(authentication));
		Map<UUID, TemplateSummary> names = names(Stream.concat(inbox.bids().stream().map(in -> in.bid().templateId()),
				inbox.answers().stream().map(own -> own.answer().templateId())));
		return new InboxResponse(inbox.bids().stream().map(in -> response(in, names)).toList(),
				inbox.answers().stream().map(own -> response(own, names)).toList(), charge.bps(), charge.fixedMinor());
	}

	@PostMapping(INBOX + "/{bidId}/answers")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public ResponseEntity<?> answer(Authentication authentication, @PathVariable UUID bidId,
			@RequestBody AnswerRequest request) {
		if (request.adcId() == null || request.priceMinor() == null || request.proceedsMinor() == null) {
			return ResponseEntity.badRequest().body("adcId, priceMinor and proceedsMinor are required");
		}
		UUID userId = CollectorActor.userId(authentication);
		if (!limiter.allow(userId)) {
			return MarketErrors.tooMany();
		}
		return ResponseEntity.ok(one(
				bidding.answer(userId, bidId, request.adcId(), request.priceMinor(), request.proceedsMinor())));
	}

	@PostMapping(INBOX + "/{bidId}/dismiss")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public ResponseEntity<Void> dismiss(Authentication authentication, @PathVariable UUID bidId) {
		bidding.dismiss(CollectorActor.userId(authentication), bidId);
		return ResponseEntity.noContent().build();
	}

	@PostMapping(INBOX + "/answers/{answerId}/withdraw")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public OwnAnswerResponse withdrawAnswer(Authentication authentication, @PathVariable UUID answerId) {
		return one(bidding.withdrawAnswer(CollectorActor.userId(authentication), answerId));
	}

	private BidResponse one(BidWithAnswers found) {
		return response(found, names(Stream.of(found.bid().templateId())));
	}

	private OwnAnswerResponse one(OwnAnswer own) {
		return response(own, names(Stream.of(own.answer().templateId())));
	}

	private Map<UUID, TemplateSummary> names(Stream<UUID> templateIds) {
		Collection<UUID> ids = templateIds.distinct().toList();
		return templates.findByIds(ids);
	}

	private static BidResponse response(BidWithAnswers found, Map<UUID, TemplateSummary> names) {
		Bid bid = found.bid();
		return new BidResponse(bid.bidId(), CardFacts.of(bid.templateId(), names), bid.priceMinor(), bid.currency(),
				bid.status(), bid.tradeId(), bid.createdAt(), bid.expiresAt(), bid.endedAt(),
				found.answers().stream().map(answer -> new AnswerResponse(answer.answerId(), answer.serial(),
						answer.priceMinor(), answer.status())).toList());
	}

	private static IncomingBidResponse response(IncomingBid in, Map<UUID, TemplateSummary> names) {
		return new IncomingBidResponse(in.bid().bidId(), CardFacts.of(in.bid().templateId(), names),
				in.bid().priceMinor(), in.bid().currency(), in.bid().expiresAt(),
				in.cards().stream().map((SellableCard card) -> new OwnCard(card.adcId(), card.serial())).toList());
	}

	private static OwnAnswerResponse response(OwnAnswer own, Map<UUID, TemplateSummary> names) {
		BidAnswer answer = own.answer();
		return new OwnAnswerResponse(answer.answerId(), answer.bidId(), CardFacts.of(answer.templateId(), names),
				answer.serial(), answer.priceMinor(), answer.chargeMinor(), answer.proceedsMinor(), answer.currency(),
				own.sold() ? OwnAnswerStatus.SOLD : OwnAnswerStatus.valueOf(answer.status().name()), own.available(),
				answer.createdAt(), answer.endedAt());
	}
}
