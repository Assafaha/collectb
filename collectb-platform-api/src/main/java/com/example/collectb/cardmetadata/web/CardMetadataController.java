package com.example.collectb.cardmetadata.web;

import java.util.concurrent.TimeUnit;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.adc.service.CardMetadataService;

/**
 * The public address of a card's metadata file (CAT-09): {@code GET /api/v1/card-metadata/{token}}, readable by anyone
 * who knows the token, which is 256 random bits that only the on-chain reveal publishes. The file is served only once
 * the card is issued and its pack is open. A token that is malformed, unknown, not written yet or still sealed gets the
 * same answer: 404, never cached, with no body that tells them apart. The body is exactly the stored bytes, so anyone can
 * hash it and compare with the hash anchored on the chain. The path is never logged. Cached for a day only, not as immutable, so a card whose pack is later voided or refunded
 * does not stay visible for long. The mint must never carry the token: it is revealed on the chain only once the pack is open.
 */
@RestController
@RequestMapping("/api/v1/card-metadata")
@CrossOrigin(origins = "*", methods = { org.springframework.web.bind.annotation.RequestMethod.GET })
public class CardMetadataController {

	private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(CardMetadataController.class);

	private final CardMetadataService metadata;

	public CardMetadataController(CardMetadataService metadata) {
		this.metadata = metadata;
	}

	@GetMapping(value = "/{token}", produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<?> file(@PathVariable String token) {
		try {
			return serve(token);
		}
		catch (RuntimeException e) {
			// only reached for a card whose file is public: the gate in the query has already passed, so a failure here
			// (storage down, object missing, hash mismatch) is an outage, not a secret. The token is never logged.
			log.error("card_metadata_unreadable {}", e.getClass().getSimpleName());
			return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).cacheControl(CacheControl.noStore())
					.contentType(MediaType.TEXT_PLAIN).body("Temporarily unavailable");
		}
	}

	private ResponseEntity<?> serve(String token) {
		return metadata.findServed(token).<ResponseEntity<?>>map(served -> ResponseEntity.ok()
				.eTag("\"" + served.sha256() + "\"")
				.cacheControl(CacheControl.maxAge(1, TimeUnit.DAYS).cachePublic())
				.contentType(MediaType.APPLICATION_JSON).body(served.bytes())).orElseGet(CardMetadataController::notFound);
	}

	private static ResponseEntity<?> notFound() {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).cacheControl(CacheControl.noStore())
				.contentType(MediaType.TEXT_PLAIN).body("Not found");
	}
}
