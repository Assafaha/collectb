package com.example.collectb.collector.web;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.audit.model.AuditAction;
import com.example.collectb.audit.model.AuditActor;
import com.example.collectb.audit.model.AuditEvent;
import com.example.collectb.audit.model.AuditOutcome;
import com.example.collectb.audit.service.AuditWriter;
import com.example.collectb.collector.service.BirthDateLockedException;
import com.example.collectb.collector.service.CollectorActor;
import com.example.collectb.collector.service.CollectorNotFoundException;
import com.example.collectb.collector.service.CollectorService;
import com.example.collectb.collector.service.CollectorStatusTransitionException;
import com.example.collectb.collector.service.InvalidNicknameException;
import com.example.collectb.collector.service.InvalidProfileDetailsException;
import com.example.collectb.collector.service.InvalidStatusChangeReasonException;
import com.example.collectb.collector.service.NicknameRefusedException;
import com.example.collectb.collector.service.NicknameService;

@RestController
public class CollectorController {

	private final CollectorService collectorService;
	private final NicknameService nicknames;
	private final AuditWriter audit;

	public CollectorController(CollectorService collectorService, NicknameService nicknames, AuditWriter audit) {
		this.audit = audit;
		this.collectorService = collectorService;
		this.nicknames = nicknames;
	}

	/** The authenticated collector's own profile. No id is accepted, so no other collector is reachable. */
	@GetMapping("/api/v1/collectors/me")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:READ')")
	public CollectorProfileResponse me(Authentication authentication) {
		return CollectorProfileResponse
				.forOwner(collectorService.getByUserId(CollectorActor.userId(authentication)));
	}

	/** Sets the authenticated collector's own details. No id is accepted, so no other collector is reachable. */
	@PutMapping("/api/v1/collectors/me/profile")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public CollectorProfileResponse declare(@RequestBody CollectorDetailsRequest request,
			Authentication authentication) {
		return CollectorProfileResponse.forOwner(collectorService.declareDetails(
				CollectorActor.userId(authentication), request.birthDate(), request.country(), request.region()));
	}

	/** Chooses or changes the authenticated collector's public nickname (CM-01). */
	@PutMapping("/api/v1/collectors/me/nickname")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public CollectorProfileResponse nickname(@RequestBody NicknameRequest request, Authentication authentication) {
		return CollectorProfileResponse
				.forOwner(nicknames.choose(CollectorActor.userId(authentication), request.nickname()));
	}

	/** Admin read of any collector. Authorization runs before the lookup, so ids cannot be probed. */
	@GetMapping("/api/v1/admin/collectors/{collectorId}")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:READ_ANY')")
	public CollectorProfileResponse getCollector(@PathVariable UUID collectorId, Authentication authentication) {
		recordRead(collectorId, authentication);
		return CollectorProfileResponse.from(collectorService.getById(collectorId));
	}

	/** Written before the data is read: what cannot be recorded is not shown (E-04). */
	private void recordRead(UUID collectorId, Authentication authentication) {
		audit.recordAlone(AuditEvent.of(AuditAction.PRIVILEGED_READ, AuditOutcome.SUCCESS,
				AuditActor.user(CollectorActor.userId(authentication))).on("COLLECTOR", collectorId));
	}

	/** Status history of any collector. */
	@GetMapping("/api/v1/admin/collectors/{collectorId}/status-history")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:READ_ANY')")
	public List<CollectorStatusChangeResponse> statusHistory(@PathVariable UUID collectorId,
			Authentication authentication) {
		recordRead(collectorId, authentication);
		return collectorService.getStatusHistory(collectorId).stream().map(CollectorStatusChangeResponse::from)
				.toList();
	}

	@PostMapping("/api/v1/admin/collectors/{collectorId}/suspend")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:SUSPEND_ANY')")
	public CollectorProfileResponse suspend(@PathVariable UUID collectorId,
			@RequestBody CollectorStatusChangeRequest request, Authentication authentication) {
		return CollectorProfileResponse.from(
				collectorService.suspend(collectorId, CollectorActor.userId(authentication), request.reason()));
	}

	@PostMapping("/api/v1/admin/collectors/{collectorId}/reinstate")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:SUSPEND_ANY')")
	public CollectorProfileResponse reinstate(@PathVariable UUID collectorId,
			@RequestBody CollectorStatusChangeRequest request, Authentication authentication) {
		return CollectorProfileResponse.from(
				collectorService.reinstate(collectorId, CollectorActor.userId(authentication), request.reason()));
	}

	@PostMapping("/api/v1/admin/collectors/{collectorId}/close")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:CLOSE_ANY')")
	public CollectorProfileResponse close(@PathVariable UUID collectorId,
			@RequestBody CollectorStatusChangeRequest request, Authentication authentication) {
		return CollectorProfileResponse.from(
				collectorService.close(collectorId, CollectorActor.userId(authentication), request.reason()));
	}

	@ExceptionHandler(CollectorStatusTransitionException.class)
	public ResponseEntity<String> handleTransition(CollectorStatusTransitionException ex) {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(ex.getMessage());
	}

	@ExceptionHandler(InvalidStatusChangeReasonException.class)
	public ResponseEntity<String> handleInvalidReason(InvalidStatusChangeReasonException ex) {
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ex.getMessage());
	}

	@ExceptionHandler(InvalidProfileDetailsException.class)
	public ResponseEntity<String> handleInvalidDetails(InvalidProfileDetailsException ex) {
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ex.getMessage());
	}

	@ExceptionHandler(BirthDateLockedException.class)
	public ResponseEntity<String> handleBirthDateLocked(BirthDateLockedException ex) {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(ex.getMessage());
	}

	@ExceptionHandler(InvalidNicknameException.class)
	public ResponseEntity<String> handleInvalidNickname(InvalidNicknameException ex) {
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(ex.getMessage());
	}

	@ExceptionHandler(NicknameRefusedException.class)
	public ResponseEntity<String> handleNicknameRefused(NicknameRefusedException ex) {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(ex.getMessage());
	}

	@ExceptionHandler(CollectorNotFoundException.class)
	public ResponseEntity<String> handleNotFound(CollectorNotFoundException ex) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ex.getMessage());
	}
}
