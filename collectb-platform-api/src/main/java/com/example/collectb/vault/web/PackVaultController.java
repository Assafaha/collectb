package com.example.collectb.vault.web;

import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.Page;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.adc.service.OpenedPack;
import com.example.collectb.adc.service.OpenedPackSummary;
import com.example.collectb.adc.service.PackIntegrityException;
import com.example.collectb.adc.service.PackNotFoundException;
import com.example.collectb.adc.service.PackNotOpenableException;
import com.example.collectb.adc.service.PackNotTransferableException;
import com.example.collectb.adc.service.PackTransferConflictException;
import com.example.collectb.adc.service.PackOpenService;
import com.example.collectb.adc.service.SealedPackSummary;
import com.example.collectb.catalog.service.TemplateSummaryService;
import com.example.collectb.collector.service.CollectorActor;
import com.example.collectb.collector.service.CollectorNotFoundException;
import com.example.collectb.collector.service.CollectorService;
import com.example.collectb.pack.service.PackNameQueryService;
import com.example.collectb.vault.PackOpeningService;
import com.example.collectb.vault.PackRecipientNotEligibleException;
import com.example.collectb.vault.PackTransferringService;

/** The collector's sealed packs (PK-32). No collector id is accepted, so only one's own packs are reachable. */
@RestController
public class PackVaultController {

	private static final int MAX_KEY_LENGTH = 100;

	private final CollectorService collectorService;
	private final PackOpenService packs;
	private final PackOpeningService opening;
	private final PackTransferringService transferring;
	private final PackNameQueryService packNames;
	private final TemplateSummaryService templates;

	public PackVaultController(CollectorService collectorService, PackOpenService packs, PackOpeningService opening,
			PackTransferringService transferring, PackNameQueryService packNames, TemplateSummaryService templates) {
		this.collectorService = collectorService;
		this.packs = packs;
		this.opening = opening;
		this.transferring = transferring;
		this.packNames = packNames;
		this.templates = templates;
	}

	@GetMapping("/api/v1/collectors/me/packs")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:READ')")
	public ResponseEntity<?> mySealedPacks(Authentication authentication, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size) {
		if (size < 1 || size > VaultController.MAX_PAGE_SIZE || page < 0 || (long) page * size > Integer.MAX_VALUE) {
			return ResponseEntity.badRequest()
					.body("page must be 0 or more and size between 1 and " + VaultController.MAX_PAGE_SIZE);
		}
		UUID collectorId = collectorService.getByUserId(CollectorActor.userId(authentication)).getCollectorId();
		Page<SealedPackSummary> held = packs.sealedPacks(collectorId, page, size);
		Map<UUID, String> names = packNames
				.namesOf(held.stream().map(SealedPackSummary::packDefinitionId).distinct().toList());
		return ResponseEntity.ok(SealedPackPageResponse.from(held, names));
	}

	@GetMapping("/api/v1/collectors/me/packs/opened")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:READ')")
	public ResponseEntity<?> myOpenedPacks(Authentication authentication, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size) {
		if (size < 1 || size > VaultController.MAX_PAGE_SIZE || page < 0 || (long) page * size > Integer.MAX_VALUE) {
			return ResponseEntity.badRequest()
					.body("page must be 0 or more and size between 1 and " + VaultController.MAX_PAGE_SIZE);
		}
		UUID collectorId = collectorService.getByUserId(CollectorActor.userId(authentication)).getCollectorId();
		Page<OpenedPackSummary> opened = packs.openedPacks(collectorId, page, size);
		Map<UUID, String> names = packNames
				.namesOf(opened.stream().map(OpenedPackSummary::packDefinitionId).distinct().toList());
		return ResponseEntity.ok(OpenedPackPageResponse.from(opened, names));
	}

	/** Safe to repeat: the collector who opened the pack gets the same cards again. */
	@PostMapping("/api/v1/collectors/me/packs/{packId}/open")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public OpenedPackResponse open(Authentication authentication, @PathVariable UUID packId) {
		OpenedPack pack = opening.open(CollectorActor.userId(authentication), packId);
		return OpenedPackResponse.from(pack, templates
				.findByIds(pack.cards().stream().map(OpenedPack.Card::templateId).distinct().toList()));
	}

	/**
	 * Gives a sealed pack to another collector. Safe to repeat with the same key: the first result is returned.
	 */
	@PostMapping("/api/v1/collectors/me/packs/{packId}/transfer")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public ResponseEntity<?> transfer(Authentication authentication, @PathVariable UUID packId,
			@RequestHeader("Idempotency-Key") String idempotencyKey, @RequestBody TransferPackRequest request) {
		if (idempotencyKey.isBlank() || idempotencyKey.length() > MAX_KEY_LENGTH) {
			return ResponseEntity.badRequest()
					.body("Idempotency-Key must be 1 to " + MAX_KEY_LENGTH + " characters");
		}
		if (request.recipientCollectorId() == null) {
			return ResponseEntity.badRequest().body("recipientCollectorId is required");
		}
		try {
			return ResponseEntity.ok(PackTransferResponse.from(transferring.transfer(
					CollectorActor.userId(authentication), packId, request.recipientCollectorId(), idempotencyKey)));
		}
		catch (IllegalArgumentException ex) {
			return ResponseEntity.badRequest().body(ex.getMessage());
		}
	}

	@ExceptionHandler(PackRecipientNotEligibleException.class)
	public ResponseEntity<String> handleRecipient(PackRecipientNotEligibleException ex) {
		return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(ex.getMessage());
	}

	@ExceptionHandler({ PackNotTransferableException.class, PackTransferConflictException.class })
	public ResponseEntity<String> handleNotTransferable(RuntimeException ex) {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(ex.getMessage());
	}

	@ExceptionHandler({ PackNotFoundException.class, CollectorNotFoundException.class })
	public ResponseEntity<String> handleNotFound(RuntimeException ex) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ex.getMessage());
	}

	@ExceptionHandler(PackNotOpenableException.class)
	public ResponseEntity<String> handleNotOpenable(PackNotOpenableException ex) {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(ex.getMessage());
	}

	/** Already logged as an alert where it was found; the reason is not the collector's to see. */
	@ExceptionHandler(PackIntegrityException.class)
	public ResponseEntity<String> handleIntegrity() {
		return ResponseEntity.status(HttpStatus.CONFLICT).body("This pack cannot be opened. Contact support.");
	}
}
