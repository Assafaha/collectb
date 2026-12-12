package com.example.collectb.pack.web;

import java.util.List;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.pack.service.PackDefinitionNotFoundException;
import com.example.collectb.pack.service.PackDefinitionService;

/** Brand-scoped pack definitions. Authorization is on every service method. */
@RestController
@RequestMapping("/api/v1/brands/{brandId}/packs")
public class PackController {

	private final PackDefinitionService service;

	public PackController(PackDefinitionService service) {
		this.service = service;
	}

	@GetMapping
	public List<PackSummaryResponse> list(@PathVariable UUID brandId) {
		return service.list(brandId).stream().map(PackSummaryResponse::from).toList();
	}

	@PostMapping
	public ResponseEntity<PackResponse> create(@PathVariable UUID brandId, @RequestBody PackRequest request,
			Authentication authentication) {
		return ResponseEntity.status(HttpStatus.CREATED)
				.body(PackResponse.from(service.create(brandId, request.toContent(), authentication)));
	}

	@GetMapping("/{packId}")
	public PackResponse get(@PathVariable UUID brandId, @PathVariable UUID packId) {
		return PackResponse.from(service.get(brandId, packId));
	}

	@PutMapping("/{packId}")
	public PackResponse update(@PathVariable UUID brandId, @PathVariable UUID packId,
			@RequestBody PackRequest request, Authentication authentication) {
		return PackResponse.from(service.update(brandId, packId, request.toContent(), version(request.version()),
				authentication));
	}

	@DeleteMapping("/{packId}")
	public ResponseEntity<Void> delete(@PathVariable UUID brandId, @PathVariable UUID packId) {
		service.delete(brandId, packId);
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/{packId}/submit-for-review")
	public PackResponse submit(@PathVariable UUID brandId, @PathVariable UUID packId) {
		return PackResponse.from(service.submitForReview(brandId, packId));
	}

	@PostMapping("/{packId}/withdraw-from-review")
	public PackResponse withdraw(@PathVariable UUID brandId, @PathVariable UUID packId) {
		return PackResponse.from(service.withdraw(brandId, packId));
	}

	@PostMapping("/{packId}/review")
	public PackResponse review(@PathVariable UUID brandId, @PathVariable UUID packId,
			@RequestBody PackReviewRequest request, Authentication authentication) {
		return PackResponse.from(service.review(brandId, packId, request.decision(), request.comment(),
				version(request.version()), authentication));
	}

	@PostMapping("/{packId}/publish")
	public PackResponse publish(@PathVariable UUID brandId, @PathVariable UUID packId,
			@RequestBody PackPublishRequest request, Authentication authentication) {
		return PackResponse.from(service.publish(brandId, packId, version(request.version()), authentication));
	}

	@PostMapping("/{packId}/retire")
	public PackResponse retire(@PathVariable UUID brandId, @PathVariable UUID packId,
			Authentication authentication) {
		return PackResponse.from(service.retire(brandId, packId, authentication));
	}

	private static long version(Long version) {
		if (version == null) {
			throw new IllegalArgumentException("version is required");
		}
		return version;
	}

	@ExceptionHandler(PackDefinitionNotFoundException.class)
	public ResponseEntity<String> handleNotFound(PackDefinitionNotFoundException ex) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ex.getMessage());
	}

	@ExceptionHandler(IllegalArgumentException.class)
	public ResponseEntity<String> handleBadRequest(IllegalArgumentException ex) {
		return ResponseEntity.badRequest().body(ex.getMessage());
	}

	@ExceptionHandler(IllegalStateException.class)
	public ResponseEntity<String> handleConflict(IllegalStateException ex) {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(ex.getMessage());
	}

	/** Stale versions and lost races; the database message is not echoed. */
	@ExceptionHandler({OptimisticLockingFailureException.class, DataIntegrityViolationException.class})
	public ResponseEntity<String> handleStale(RuntimeException ex) {
		return ResponseEntity.status(HttpStatus.CONFLICT).body("The pack changed; reload it and try again");
	}
}
