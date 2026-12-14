package com.example.collectb.admin.web;

import java.time.Instant;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.catalog.service.CatalogActor;
import com.example.collectb.commerce.service.OrderNotFoundException;
import com.example.collectb.commerce.service.PackNotRefundableException;
import com.example.collectb.commerce.service.PackRefund;
import com.example.collectb.commerce.service.RefundService;

/** The refund safeguard (PK-35). Who may use it is decided on {@link RefundService}. */
@RestController
public class AdminPackRefundController {

	private static final int MAX_REASON_LENGTH = 500;

	public record RefundPackRequest(String reason) {
	}

	public record RefundPackResponse(UUID refundId, UUID packId, UUID orderId, String status, Instant requestedAt) {
	}

	private final RefundService refunds;

	public AdminPackRefundController(RefundService refunds) {
		this.refunds = refunds;
	}

	/** Safe to repeat: there is one refund per pack. */
	@PostMapping("/api/v1/admin/packs/{packId}/refund")
	public ResponseEntity<?> refund(Authentication authentication, @PathVariable UUID packId,
			@RequestBody RefundPackRequest request) {
		if (request.reason() == null || request.reason().isBlank() || request.reason().length() > MAX_REASON_LENGTH) {
			return ResponseEntity.badRequest().body("reason must be 1 to " + MAX_REASON_LENGTH + " characters");
		}
		PackRefund refund = refunds.refund(packId, CatalogActor.userId(authentication), request.reason());
		return ResponseEntity.ok(new RefundPackResponse(refund.refundId(), refund.packId(), refund.orderId(),
				refund.orderStatus().name(), refund.requestedAt()));
	}

	@ExceptionHandler(OrderNotFoundException.class)
	public ResponseEntity<String> handleNotFound() {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body("No sale of this pack");
	}

	@ExceptionHandler(PackNotRefundableException.class)
	public ResponseEntity<String> handleNotRefundable(PackNotRefundableException ex) {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(ex.getMessage());
	}
}
