package com.example.collectb.collector.web;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.collector.service.CollectorActor;
import com.example.collectb.collector.service.CollectorNotFoundException;
import com.example.collectb.collector.service.CollectorService;

@RestController
public class CollectorController {

	private final CollectorService collectorService;

	public CollectorController(CollectorService collectorService) {
		this.collectorService = collectorService;
	}

	/** The authenticated collector's own profile. No id is accepted, so no other collector is reachable. */
	@GetMapping("/api/v1/collectors/me")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:READ')")
	public CollectorProfileResponse me(Authentication authentication) {
		return CollectorProfileResponse.from(collectorService.getByUserId(CollectorActor.userId(authentication)));
	}

	/** Admin read of any collector. Authorization runs before the lookup, so ids cannot be probed. */
	@GetMapping("/api/v1/admin/collectors/{collectorId}")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:READ_ANY')")
	public CollectorProfileResponse getCollector(@PathVariable UUID collectorId) {
		return CollectorProfileResponse.from(collectorService.getById(collectorId));
	}

	@ExceptionHandler(CollectorNotFoundException.class)
	public ResponseEntity<String> handleNotFound(CollectorNotFoundException ex) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ex.getMessage());
	}
}
