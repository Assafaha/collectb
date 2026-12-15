package com.example.collectb.purchase.web;

import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.collector.service.CollectorActor;
import com.example.collectb.collector.service.CollectorNotFoundException;
import com.example.collectb.collector.service.CollectorService;
import com.example.collectb.commerce.service.BuyerNotEligibleException;
import com.example.collectb.commerce.service.BuyerRestrictedException;
import com.example.collectb.commerce.service.CheckoutHoldService;
import com.example.collectb.commerce.service.CheckoutIdempotencyConflictException;
import com.example.collectb.commerce.service.HoldLimitExceededException;
import com.example.collectb.commerce.service.HoldOrder;
import com.example.collectb.commerce.service.HoldRateLimitExceededException;
import com.example.collectb.commerce.service.OrderNotCancellableException;
import com.example.collectb.commerce.service.OrderNotFoundException;
import com.example.collectb.commerce.service.OrderNotPayableException;
import com.example.collectb.commerce.service.PackNotOfferableException;
import com.example.collectb.commerce.service.PackSoldOutException;
import com.example.collectb.commerce.service.PaymentPort;
import com.example.collectb.commerce.service.PurchaseCheckUnavailableException;
import com.example.collectb.commerce.service.PurchaseLimitExceededException;
import com.example.collectb.commerce.service.PurchaseNotAllowedException;
import com.example.collectb.commerce.service.PurchaseService;
import com.example.collectb.pack.service.PackNameQueryService;

/**
 * A collector buys a sealed pack (PK-50): hold it, pay, follow the order. Offers are the public pack list; the packs
 * themselves are in the vault endpoints. The buyer is always the authenticated collector, and another collector's order
 * answers exactly like one that does not exist. Errors are fixed texts: several causes carry ids or internal reasons.
 */
@RestController
public class CollectorPurchaseController {

	private static final int MAX_KEY_LENGTH = 100;
	private static final String ORDERS = "/api/v1/collectors/me/orders";

	private final CollectorService collectors;
	private final CheckoutHoldService holds;
	private final PurchaseService purchases;
	private final PackNameQueryService packNames;
	private final ObjectProvider<PaymentPort> paymentPort;
	private final PurchaseRateLimiter limiter;

	public CollectorPurchaseController(CollectorService collectors, CheckoutHoldService holds,
			PurchaseService purchases, PackNameQueryService packNames, ObjectProvider<PaymentPort> paymentPort,
			PurchaseRateLimiter limiter) {
		this.collectors = collectors;
		this.holds = holds;
		this.purchases = purchases;
		this.packNames = packNames;
		this.paymentPort = paymentPort;
		this.limiter = limiter;
	}

	/** Holds one pack. 201 for a new hold, 200 when the key was used before for the same pack. */
	@PostMapping(ORDERS)
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public ResponseEntity<?> checkout(Authentication authentication,
			@RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
			@RequestBody CheckoutRequest request) {
		if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > MAX_KEY_LENGTH) {
			return ResponseEntity.badRequest()
					.body("Idempotency-Key must be 1 to " + MAX_KEY_LENGTH + " characters");
		}
		if (request.packDefinitionId() == null) {
			return ResponseEntity.badRequest().body("packDefinitionId is required");
		}
		ResponseEntity<?> refused = refuseSale(authentication);
		if (refused != null) {
			return refused;
		}
		CheckoutHoldService.HoldResult result = holds.hold(collector(authentication), request.packDefinitionId(),
				idempotencyKey);
		return ResponseEntity.status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
				.body(response(result.order()));
	}

	/** Starts payment. The order is paid and filled later, so follow it. Safe to repeat. */
	@PostMapping(ORDERS + "/{orderId}/pay")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public ResponseEntity<?> pay(Authentication authentication, @PathVariable UUID orderId) {
		ResponseEntity<?> refused = refuseSale(authentication);
		return refused != null ? refused
				: ResponseEntity.ok(response(purchases.pay(orderId, collector(authentication))));
	}

	@GetMapping(ORDERS + "/{orderId}")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:READ')")
	public OrderResponse order(Authentication authentication, @PathVariable UUID orderId) {
		return response(holds.get(orderId, collector(authentication)));
	}

	/** Gives a hold up, freeing its stock. */
	@PostMapping(ORDERS + "/{orderId}/cancel")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public OrderResponse cancel(Authentication authentication, @PathVariable UUID orderId) {
		return response(holds.cancel(orderId, collector(authentication)));
	}

	/** Why no sale may start now, or null. Without a provider a hold would reserve stock nobody can pay for. */
	private ResponseEntity<?> refuseSale(Authentication authentication) {
		if (!limiter.allow(CollectorActor.userId(authentication))) {
			return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).header(HttpHeaders.RETRY_AFTER, "60")
					.body("Too many requests. Try again in a minute.");
		}
		if (paymentPort.getIfAvailable() == null) {
			return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("Purchases are not available");
		}
		return null;
	}

	private UUID collector(Authentication authentication) {
		return collectors.getByUserId(CollectorActor.userId(authentication)).getCollectorId();
	}

	private OrderResponse response(HoldOrder order) {
		return OrderResponse.from(order,
				packNames.namesOf(List.of(order.packDefinitionId())).get(order.packDefinitionId()));
	}

	/** Fixed sentences the portal can show as they are; the reason also tells it what to offer the collector. */
	@ExceptionHandler(BuyerRestrictedException.class)
	ResponseEntity<String> restricted(BuyerRestrictedException ex) {
		return error(HttpStatus.FORBIDDEN, switch (ex.reason()) {
			case AGE_UNCONFIRMED -> "Confirm your birth date in your profile to buy packs";
			case UNDERAGE -> "Packs are sold only to adults";
			case LOCATION_UNKNOWN -> "Add your country in your profile to buy packs";
			case LOCATION_BLOCKED -> "Packs are not available where you are";
		});
	}

	@ExceptionHandler(BuyerNotEligibleException.class)
	ResponseEntity<String> notEligible() {
		return error(HttpStatus.FORBIDDEN, "This account cannot buy packs");
	}

	@ExceptionHandler({ OrderNotFoundException.class, CollectorNotFoundException.class })
	ResponseEntity<String> notFound() {
		return error(HttpStatus.NOT_FOUND, "Not found");
	}

	@ExceptionHandler(PackSoldOutException.class)
	ResponseEntity<String> soldOut() {
		return error(HttpStatus.CONFLICT, "Sold out");
	}

	@ExceptionHandler(PackNotOfferableException.class)
	ResponseEntity<String> notOnSale() {
		return error(HttpStatus.CONFLICT, "This pack is not on sale");
	}

	@ExceptionHandler(CheckoutIdempotencyConflictException.class)
	ResponseEntity<String> keyReused() {
		return error(HttpStatus.CONFLICT, "This Idempotency-Key was used for another pack");
	}

	@ExceptionHandler(HoldLimitExceededException.class)
	ResponseEntity<String> tooManyHolds() {
		return error(HttpStatus.CONFLICT, "Too many packs are held. Pay or cancel one first.");
	}

	@ExceptionHandler(PurchaseLimitExceededException.class)
	ResponseEntity<String> purchaseLimit() {
		return error(HttpStatus.CONFLICT, "You have reached the purchase limit for this pack");
	}

	@ExceptionHandler(HoldRateLimitExceededException.class)
	ResponseEntity<String> tooManyUnpaid() {
		return error(HttpStatus.TOO_MANY_REQUESTS, "Too many unpaid checkouts today");
	}

	@ExceptionHandler({ OrderNotPayableException.class, PurchaseNotAllowedException.class })
	ResponseEntity<String> notPayable() {
		return error(HttpStatus.CONFLICT, "This order cannot be paid");
	}

	@ExceptionHandler(OrderNotCancellableException.class)
	ResponseEntity<String> notCancellable() {
		return error(HttpStatus.CONFLICT, "This order can no longer be cancelled");
	}

	@ExceptionHandler(PurchaseCheckUnavailableException.class)
	ResponseEntity<String> unavailable() {
		return error(HttpStatus.SERVICE_UNAVAILABLE, "Try again shortly");
	}

	private static ResponseEntity<String> error(HttpStatus status, String message) {
		return ResponseEntity.status(status).body(message);
	}
}
