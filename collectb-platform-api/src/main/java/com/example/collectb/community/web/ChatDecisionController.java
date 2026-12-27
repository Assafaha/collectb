package com.example.collectb.community.web;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.collector.service.CollectorActor;
import com.example.collectb.community.service.ChatAppealService;
import com.example.collectb.community.service.ChatAppealService.AppealState;
import com.example.collectb.community.service.ChatBrandPolicy;
import com.example.collectb.community.service.ChatBrandPolicy.BrandRoom;
import com.example.collectb.community.service.ChatRefusedException;
import com.example.collectb.community.service.ChatRefusedException.Reason;
import com.example.collectb.community.service.ModerationAction;
import com.example.collectb.community.service.ReportReason;
import com.example.collectb.web.RequestRateLimiter;

/** What moderators decided about the caller, and asking the platform to look again (CM-06). Works while banned. */
@RestController
@RequestMapping("/api/v1/community/me/decisions")
@PreAuthorize("hasAuthority('CHAT:PARTICIPATE')")
@ConditionalOnProperty("collectb.community.enabled")
public class ChatDecisionController {

	/**
	 * @param brandName the room; null for all rooms, or when the brand has none any more
	 * @param everyRoom a mute or ban in all rooms
	 * @param text what the removed message said
	 * @param canAppeal in force, and not asked about before
	 */
	public record DecisionResponse(UUID decisionId, ModerationAction action, String brandName, boolean everyRoom,
			boolean byPlatform, ReportReason reason, String text, Instant createdAt, Instant until, boolean inForce,
			AppealState appeal, boolean canAppeal) {
	}

	public record DecisionsResponse(List<DecisionResponse> items) {
	}

	public record AppealRequest(String text) {
	}

	private final ChatAppealService appeals;
	private final ChatBrandPolicy brands;
	private final RequestRateLimiter limiter = new RequestRateLimiter(20);

	public ChatDecisionController(ChatAppealService appeals, ChatBrandPolicy brands) {
		this.appeals = appeals;
		this.brands = brands;
	}

	@GetMapping
	public DecisionsResponse decisions(Authentication authentication) {
		return new DecisionsResponse(appeals.decisions(CollectorActor.userId(authentication)).stream()
				.map(decision -> new DecisionResponse(decision.decisionId(), decision.action(),
						decision.brandId() == null ? null
								: brands.room(decision.brandId()).map(BrandRoom::brandName).orElse(null),
						decision.brandId() == null, decision.byPlatform(), decision.reason(), decision.text(),
						decision.createdAt(), decision.until(), decision.inForce(), decision.appeal(),
						decision.inForce() && decision.appeal() == null))
				.toList());
	}

	@PostMapping("/{decisionId}/appeal")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void appeal(Authentication authentication, @PathVariable UUID decisionId, @RequestBody AppealRequest request) {
		UUID userId = CollectorActor.userId(authentication);
		if (!limiter.allow(userId)) {
			throw new ChatRefusedException(Reason.TOO_MANY);
		}
		appeals.appeal(userId, decisionId, request.text());
	}
}
