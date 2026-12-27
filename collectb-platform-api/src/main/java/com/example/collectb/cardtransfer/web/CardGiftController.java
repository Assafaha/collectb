package com.example.collectb.cardtransfer.web;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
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
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.adc.service.CardGift;
import com.example.collectb.adc.service.CardNotFoundException;
import com.example.collectb.adc.service.CardNotMovableException;
import com.example.collectb.adc.service.TooManyOpenGiftsException;
import com.example.collectb.cardtransfer.CardGiftingService;
import com.example.collectb.cardtransfer.GiftException;
import com.example.collectb.catalog.service.TemplateSummary;
import com.example.collectb.catalog.service.TemplateSummaryService;
import com.example.collectb.collector.service.CollectorActor;
import com.example.collectb.collector.service.CollectorNotFoundException;
import com.example.collectb.web.RequestRateLimiter;

/**
 * Sending a card to another collector (TR-06). The caller is always the signed-in collector; the other one is named
 * only by their code and never described in an answer. Present only where the job that makes the chain follow runs.
 */
@RestController
@ConditionalOnProperty(name = "collectb.card-transfer.enabled", havingValue = "true")
public class CardGiftController {

	private static final int MAX_KEY_LENGTH = 100;
	private static final int MAX_CODE_LENGTH = 40;

	public record SendCardRequest(String recipientCode) {
	}

	/** @param adcId for the sender only; the recipient learns the card's id when it is theirs */
	public record GiftResponse(UUID giftId, String direction, CardGift.Status status, UUID adcId, UUID templateId,
			String templateName, String rarity, Integer editionSize, long serial, Instant createdAt, Instant expiresAt,
			Instant endedAt) {

		static GiftResponse from(CardGift gift, boolean incoming, TemplateSummary template) {
			return new GiftResponse(gift.giftId(), incoming ? "INCOMING" : "OUTGOING", gift.status(),
					incoming ? null : gift.adcId(), gift.templateId(), template == null ? null : template.displayName(),
					template == null ? null : template.rarity(), template == null ? null : template.editionSize(),
					gift.serial(), gift.createdAt(), gift.expiresAt(), gift.endedAt());
		}
	}

	public record GiftListResponse(List<GiftResponse> items) {
	}

	private final CardGiftingService gifting;
	private final TemplateSummaryService templates;
	private final RequestRateLimiter limiter;

	public CardGiftController(CardGiftingService gifting, TemplateSummaryService templates,
			@Value("${collectb.card-transfer.offers-per-minute:10}") int offersPerMinute) {
		this.gifting = gifting;
		this.templates = templates;
		this.limiter = new RequestRateLimiter(offersPerMinute);
	}

	/** Safe to repeat with the same key: the first offer is returned. */
	@PostMapping("/api/v1/collectors/me/adcs/{adcId}/gift")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public ResponseEntity<?> send(Authentication authentication, @PathVariable UUID adcId,
			@RequestHeader("Idempotency-Key") String idempotencyKey, @RequestBody SendCardRequest request) {
		if (idempotencyKey.isBlank() || idempotencyKey.length() > MAX_KEY_LENGTH) {
			return ResponseEntity.badRequest().body("Idempotency-Key must be 1 to " + MAX_KEY_LENGTH + " characters");
		}
		String code = request.recipientCode();
		if (code == null || code.isBlank() || code.length() > MAX_CODE_LENGTH) {
			return ResponseEntity.badRequest().body("Enter the other collector's code.");
		}
		UUID userId = CollectorActor.userId(authentication);
		if (!limiter.allow(userId)) {
			return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body("Too many attempts. Wait a minute and try again.");
		}
		return ResponseEntity.ok(one(gifting.offer(userId, adcId, code, idempotencyKey), false));
	}

	@GetMapping("/api/v1/collectors/me/gifts")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:READ')")
	public GiftListResponse mine(Authentication authentication) {
		CardGiftingService.Offers offers = gifting.offersOf(CollectorActor.userId(authentication));
		Map<UUID, TemplateSummary> names = templates
				.findByIds(offers.gifts().stream().map(CardGift::templateId).distinct().toList());
		return new GiftListResponse(offers.gifts().stream().map(gift -> GiftResponse.from(gift,
				gift.toCollectorId().equals(offers.collectorId()), names.get(gift.templateId()))).toList());
	}

	@PostMapping("/api/v1/collectors/me/gifts/{giftId}/accept")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public GiftResponse accept(Authentication authentication, @PathVariable UUID giftId) {
		return one(gifting.accept(CollectorActor.userId(authentication), giftId), true);
	}

	@PostMapping("/api/v1/collectors/me/gifts/{giftId}/decline")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public GiftResponse decline(Authentication authentication, @PathVariable UUID giftId) {
		return one(gifting.decline(CollectorActor.userId(authentication), giftId), true);
	}

	@PostMapping("/api/v1/collectors/me/gifts/{giftId}/cancel")
	@PreAuthorize("hasAuthority('COLLECTOR_PROFILE:WRITE')")
	public GiftResponse cancel(Authentication authentication, @PathVariable UUID giftId) {
		return one(gifting.cancel(CollectorActor.userId(authentication), giftId), false);
	}

	private GiftResponse one(CardGift gift, boolean incoming) {
		return GiftResponse.from(gift, incoming, templates.findByIds(List.of(gift.templateId())).get(gift.templateId()));
	}

	@ExceptionHandler(GiftException.class)
	public ResponseEntity<String> handleGift(GiftException ex) {
		return ResponseEntity.status(ex.status()).body(ex.getMessage());
	}

	@ExceptionHandler({ CardNotMovableException.class, TooManyOpenGiftsException.class })
	public ResponseEntity<String> handleConflict(RuntimeException ex) {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(ex.getMessage());
	}

	@ExceptionHandler({ CardNotFoundException.class, CollectorNotFoundException.class })
	public ResponseEntity<String> handleNotFound(RuntimeException ex) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ex.getMessage());
	}
}
