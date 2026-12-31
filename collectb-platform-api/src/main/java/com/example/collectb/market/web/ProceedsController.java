package com.example.collectb.market.web;

import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.collector.service.CollectorActor;
import com.example.collectb.collector.service.CollectorEligibilityPolicy;
import com.example.collectb.collector.service.CollectorEligibilityResult.Eligible;
import com.example.collectb.collector.service.CollectorService;
import com.example.collectb.commerce.service.SellerProceedsService;
import com.example.collectb.commerce.service.SellerProceedsService.Proceeds;

/** What the signed-in collector earned by selling cards, and taking it out (TR-12). */
@RestController
@ConditionalOnProperty(name = "collectb.market.enabled", havingValue = "true")
public class ProceedsController {

	private static final String PROCEEDS = "/api/v1/collectors/me/proceeds";
	private static final int MAX_KEY_LENGTH = 100;

	private final CollectorService collectors;
	private final CollectorEligibilityPolicy eligibility;
	private final SellerProceedsService proceeds;

	public ProceedsController(CollectorService collectors, CollectorEligibilityPolicy eligibility,
			SellerProceedsService proceeds) {
		this.collectors = collectors;
		this.eligibility = eligibility;
		this.proceeds = proceeds;
	}

	@GetMapping(PROCEEDS)
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:READ')")
	public Proceeds mine(Authentication authentication) {
		return proceeds.of(collectors.getByUserId(CollectorActor.userId(authentication)).getCollectorId());
	}

	/** Takes out everything available. Safe to repeat with the same key. A suspended account's money waits. */
	@PostMapping(PROCEEDS + "/withdraw")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public ResponseEntity<?> withdraw(Authentication authentication,
			@RequestHeader("Idempotency-Key") String idempotencyKey) {
		if (idempotencyKey.isBlank() || idempotencyKey.length() > MAX_KEY_LENGTH) {
			return ResponseEntity.badRequest().body("Idempotency-Key must be 1 to " + MAX_KEY_LENGTH + " characters");
		}
		UUID userId = CollectorActor.userId(authentication);
		if (!(eligibility.evaluateByUserId(userId) instanceof Eligible seller)) {
			throw new AccessDeniedException("This account cannot withdraw money");
		}
		proceeds.withdraw(seller.collectorId(), idempotencyKey);
		return ResponseEntity.ok(proceeds.of(seller.collectorId()));
	}
}
