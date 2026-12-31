package com.example.collectb.market.web;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.catalog.service.TemplateSummaryService;
import com.example.collectb.collector.service.CollectorActor;
import com.example.collectb.collector.service.CollectorService;
import com.example.collectb.commerce.model.TradeOrder;
import com.example.collectb.commerce.service.PaymentPort;
import com.example.collectb.commerce.service.TradeService;
import com.example.collectb.market.CardBiddingService;
import com.example.collectb.market.model.BidAnswer;
import com.example.collectb.market.service.BidService;
import com.example.collectb.market.web.BidController.CardFacts;
import com.example.collectb.web.RequestRateLimiter;

/**
 * Buying the card of a chosen answer (TR-11): choose, pay, follow. For the signed-in buyer only; another buyer's trade
 * answers like one that does not exist, and nothing says who the seller is.
 */
@RestController
@ConditionalOnProperty(name = "collectb.market.enabled", havingValue = "true")
public class TradeController {

	private static final String TRADES = "/api/v1/collectors/me/trades/{tradeId}";

	/** @param expiresAt until when the card is reserved, while it is not paid */
	public record TradeResponse(UUID tradeId, UUID bidId, CardFacts card, long serial, long priceMinor, String currency,
			TradeOrder.Status status, Instant expiresAt) {
	}

	private final CardBiddingService bidding;
	private final CollectorService collectors;
	private final TradeService trades;
	private final BidService bids;
	private final TemplateSummaryService templates;
	private final ObjectProvider<PaymentPort> paymentPort;
	private final RequestRateLimiter limiter;

	public TradeController(CardBiddingService bidding, CollectorService collectors, TradeService trades, BidService bids,
			TemplateSummaryService templates, ObjectProvider<PaymentPort> paymentPort,
			@Value("${collectb.market.requests-per-minute:20}") int requestsPerMinute) {
		this.bidding = bidding;
		this.collectors = collectors;
		this.trades = trades;
		this.bids = bids;
		this.templates = templates;
		this.paymentPort = paymentPort;
		this.limiter = new RequestRateLimiter(requestsPerMinute);
	}

	/** Reserves the card for the buyer. Repeating it returns the same trade while that one stands. */
	@PostMapping("/api/v1/collectors/me/bids/{bidId}/answers/{answerId}/confirm")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public ResponseEntity<?> confirm(Authentication authentication, @PathVariable UUID bidId,
			@PathVariable UUID answerId) {
		ResponseEntity<?> refused = refuseSale(authentication);
		return refused != null ? refused
				: ResponseEntity.ok(response(bidding.confirm(CollectorActor.userId(authentication), bidId, answerId)));
	}

	/** Starts the payment; the card follows, so ask for the trade again. Safe to repeat. */
	@PostMapping(TRADES + "/pay")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public ResponseEntity<?> pay(Authentication authentication, @PathVariable UUID tradeId) {
		ResponseEntity<?> refused = refuseSale(authentication);
		return refused != null ? refused : ResponseEntity.ok(response(trades.pay(tradeId, buyer(authentication))));
	}

	@PostMapping(TRADES + "/cancel")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public TradeResponse cancel(Authentication authentication, @PathVariable UUID tradeId) {
		return response(trades.cancel(tradeId, buyer(authentication)));
	}

	@GetMapping(TRADES)
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:READ')")
	public TradeResponse trade(Authentication authentication, @PathVariable UUID tradeId) {
		return response(trades.get(tradeId, buyer(authentication)));
	}

	/** Why no sale may start now, or null. Without a provider a card would be reserved that nobody can pay for. */
	private ResponseEntity<?> refuseSale(Authentication authentication) {
		if (!limiter.allow(CollectorActor.userId(authentication))) {
			return MarketErrors.tooMany();
		}
		return paymentPort.getIfAvailable() != null ? null
				: ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("Purchases are not available.");
	}

	private UUID buyer(Authentication authentication) {
		return collectors.getByUserId(CollectorActor.userId(authentication)).getCollectorId();
	}

	private TradeResponse response(TradeOrder trade) {
		BidAnswer answer = bids.findAnswer(trade.answerId()).orElseThrow();
		return new TradeResponse(trade.tradeId(), answer.bidId(),
				CardFacts.of(answer.templateId(), templates.findByIds(List.of(answer.templateId()))), answer.serial(),
				trade.priceMinor(), trade.currency(), trade.status(), trade.expiresAt());
	}
}
