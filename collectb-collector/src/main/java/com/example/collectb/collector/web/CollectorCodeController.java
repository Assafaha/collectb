package com.example.collectb.collector.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.collector.service.CollectorActor;
import com.example.collectb.collector.service.CollectorCodeService;
import com.example.collectb.collector.service.CollectorNotFoundException;

/** The authenticated collector's own code (TR-05). No id is accepted, so no other collector's code is reachable. */
@RestController
public class CollectorCodeController {

	/** @param code grouped for reading aloud, such as {@code K7QM-2XRD-9HTB} */
	public record CollectorCodeResponse(String code) {

		static CollectorCodeResponse of(String code) {
			return new CollectorCodeResponse(code.replaceAll("(.{4})(?=.)", "$1-"));
		}
	}

	private final CollectorCodeService codes;

	public CollectorCodeController(CollectorCodeService codes) {
		this.codes = codes;
	}

	@GetMapping("/api/v1/collectors/me/code")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:READ')")
	public CollectorCodeResponse mine(Authentication authentication) {
		return CollectorCodeResponse.of(codes.codeOf(CollectorActor.userId(authentication)));
	}

	@PostMapping("/api/v1/collectors/me/code/renew")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public CollectorCodeResponse renew(Authentication authentication) {
		return CollectorCodeResponse.of(codes.renew(CollectorActor.userId(authentication)));
	}

	@ExceptionHandler(CollectorNotFoundException.class)
	public ResponseEntity<String> handleNotFound(CollectorNotFoundException ex) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ex.getMessage());
	}
}
