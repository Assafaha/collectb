package com.example.collectb.admin.web;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.brand.service.BrandNotFoundException;
import com.example.collectb.catalog.service.CatalogActor;
import com.example.collectb.commerce.model.PayoutBatch;
import com.example.collectb.commerce.service.PayoutLedgerService;
import com.example.collectb.commerce.service.PayoutRefusedException;

/** The mock payout run (PK-41). Who may use it is decided on {@link PayoutLedgerService}. */
@RestController
public class AdminPayoutController {

	private static final int MAX_KEY_LENGTH = 100;

	private final PayoutLedgerService payouts;

	public AdminPayoutController(PayoutLedgerService payouts) {
		this.payouts = payouts;
	}

	/** Safe to repeat with the same key. */
	@PostMapping("/api/v1/admin/brands/{brandId}/payouts")
	public ResponseEntity<?> run(Authentication authentication, @PathVariable UUID brandId,
			@RequestHeader("Idempotency-Key") String key, @RequestParam(required = false) String currency) {
		if (currency != null && !currency.matches("[A-Z]{3}")) {
			return ResponseEntity.badRequest().body("currency must be an ISO code");
		}
		if (key.isBlank() || key.length() > MAX_KEY_LENGTH) {
			return ResponseEntity.badRequest().body("Idempotency-Key must be 1 to " + MAX_KEY_LENGTH + " characters");
		}
		PayoutBatch batch = payouts.run(brandId, currency, key, CatalogActor.userId(authentication));
		return ResponseEntity.ok(batch);
	}

	@ExceptionHandler(PayoutRefusedException.class)
	public ResponseEntity<String> handleRefused(PayoutRefusedException ex) {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(ex.reason().name());
	}

	@ExceptionHandler(BrandNotFoundException.class)
	public ResponseEntity<String> handleNotFound() {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body("No such brand");
	}
}
