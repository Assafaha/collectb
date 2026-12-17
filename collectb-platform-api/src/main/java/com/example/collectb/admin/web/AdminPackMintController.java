package com.example.collectb.admin.web;

import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.adc.service.PackMintConflictException;
import com.example.collectb.adc.service.PackMintNotFoundException;
import com.example.collectb.catalog.service.CatalogActor;
import com.example.collectb.packmint.PackMintOperatorService;

/** Stuck pack mints (PK-34d). Who may act is decided on {@link PackMintOperatorService}. */
@RestController
@ConditionalOnProperty(name = "collectb.pack-mint.enabled", havingValue = "true")
public class AdminPackMintController {

	private static final int MAX_REASON_LENGTH = 500;

	/** {@code attempt} is the attempt the administrator looked at; an action on an older one is refused. */
	public record PackMintActionRequest(Integer attempt, String reason) {
	}

	public record PackMintActionResponse(UUID packId, int attempt) {
	}

	private final PackMintOperatorService operator;

	public AdminPackMintController(PackMintOperatorService operator) {
		this.operator = operator;
	}

	@PostMapping("/api/v1/admin/packs/{packId}/mint/retry")
	public ResponseEntity<?> retry(Authentication authentication, @PathVariable UUID packId,
			@RequestBody PackMintActionRequest request) {
		if (invalid(request)) {
			return badRequest();
		}
		int next = operator.retry(packId, request.attempt(), CatalogActor.userId(authentication), request.reason());
		return ResponseEntity.ok(new PackMintActionResponse(packId, next));
	}

	@PostMapping("/api/v1/admin/packs/{packId}/mint/release")
	public ResponseEntity<?> release(Authentication authentication, @PathVariable UUID packId,
			@RequestBody PackMintActionRequest request) {
		if (invalid(request)) {
			return badRequest();
		}
		operator.release(packId, request.attempt(), CatalogActor.userId(authentication), request.reason());
		return ResponseEntity.ok(new PackMintActionResponse(packId, request.attempt()));
	}

	private static boolean invalid(PackMintActionRequest request) {
		return request.attempt() == null || request.attempt() < 1 || request.reason() == null
				|| request.reason().isBlank() || request.reason().length() > MAX_REASON_LENGTH
				|| request.reason().indexOf(0) >= 0;
	}

	private static ResponseEntity<String> badRequest() {
		return ResponseEntity.badRequest()
				.body("attempt must be a positive number and reason 1 to " + MAX_REASON_LENGTH + " characters");
	}

	@ExceptionHandler(PackMintNotFoundException.class)
	public ResponseEntity<String> handleNotFound(PackMintNotFoundException ex) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ex.getMessage());
	}

	@ExceptionHandler(PackMintConflictException.class)
	public ResponseEntity<String> handleConflict(PackMintConflictException ex) {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(ex.getMessage());
	}
}
