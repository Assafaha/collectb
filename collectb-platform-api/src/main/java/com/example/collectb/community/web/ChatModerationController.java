package com.example.collectb.community.web;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.collector.service.CollectorActor;
import com.example.collectb.community.service.ChatModerationQueueService;
import com.example.collectb.community.service.ChatModerationQueueService.ActiveRestriction;
import com.example.collectb.community.service.ChatModerationQueueService.Entry;
import com.example.collectb.community.service.ChatModerationQueueService.Items;
import com.example.collectb.community.service.ChatModerationQueueService.ReportedMessage;
import com.example.collectb.community.service.ChatModerationService;
import com.example.collectb.community.service.ModerationAction;
import com.example.collectb.community.service.Moderator;
import com.example.collectb.community.service.ReportReason;
import com.example.collectb.community.service.RestrictionKind;
import com.example.collectb.community.web.ModerationRequests.NoteRequest;
import com.example.collectb.community.web.ModerationRequests.RemoveRequest;
import com.example.collectb.community.web.ModerationRequests.RestrictRequest;
import com.example.collectb.community.web.ModerationRequests.SlowModeRequest;

/**
 * A brand moderates its own room (CM-06). Only Brand Admins of that very brand; every other room, whether it exists or
 * not, gives the same 403. Answers name people by nickname only, and say nothing about threat or child-safety reports.
 */
@RestController
@RequestMapping("/api/v1/community/rooms/{brandId}/moderation")
@PreAuthorize("hasAuthority('CHAT_ROOM:MODERATE') "
		+ "and @brandScopeAuthorizationService.hasBrandRole(authentication, #brandId, 'BRAND_ADMIN')")
@ConditionalOnProperty("collectb.community.enabled")
public class ChatModerationController {

	/** @param nickname null when the account is closed, here and below */
	public record ReportResponse(UUID messageId, String nickname, String text, Instant createdAt, String state,
			Map<ReportReason, Long> reasons, Instant firstReportedAt) {
	}

	public record RestrictionResponse(long no, UUID restrictionId, String nickname, RestrictionKind kind, ReportReason reason,
			String note, Instant createdAt, Instant until) {
	}

	/** @param mine the caller did it; otherwise a colleague, or the platform, whose reasons are not given */
	public record LogResponse(long no, ModerationAction action, UUID messageId, String text, String nickname,
			boolean mine, boolean byPlatform, ReportReason reason, String note, Instant createdAt) {
	}

	private final ChatModerationService moderation;
	private final ChatModerationQueueService queue;
	private final ChatNicknames nicknames;

	public ChatModerationController(ChatModerationService moderation, ChatModerationQueueService queue,
			ChatNicknames nicknames) {
		this.moderation = moderation;
		this.queue = queue;
		this.nicknames = nicknames;
	}

	@GetMapping("/reports")
	public Items<ReportResponse> reports(@PathVariable UUID brandId) {
		Items<ReportedMessage> found = queue.reports(brandId);
		Map<UUID, String> names = nicknames.of(found.items().stream().map(ReportedMessage::authorCollectorId).toList());
		return new Items<>(found.items().stream()
				.map(item -> new ReportResponse(item.messageId(), names.get(item.authorCollectorId()), item.text(),
						item.createdAt(), item.state(), item.reasons(), item.firstReportedAt()))
				.toList(), found.more());
	}

	@GetMapping("/restrictions")
	public Items<RestrictionResponse> restrictions(@PathVariable UUID brandId,
			@RequestParam(required = false) Long before) {
		Items<ActiveRestriction> found = queue.restrictions(brandId, before);
		Map<UUID, String> names = nicknames.of(found.items().stream().map(ActiveRestriction::collectorId).toList());
		return new Items<>(found.items().stream()
				.map(item -> new RestrictionResponse(item.no(), item.restrictionId(), names.get(item.collectorId()), item.kind(),
						item.reason(), item.note(), item.createdAt(), item.until()))
				.toList(), found.more());
	}

	@GetMapping("/log")
	public Items<LogResponse> log(Authentication authentication, @PathVariable UUID brandId,
			@RequestParam(required = false) Long before) {
		UUID caller = CollectorActor.userId(authentication);
		Items<Entry> found = queue.log(brandId, before);
		Map<UUID, String> names = nicknames.of(found.items().stream().map(Entry::collectorId).toList());
		return new Items<>(found.items().stream()
				.map(item -> new LogResponse(item.no(), item.action(), item.messageId(), item.messageText(),
						names.get(item.collectorId()), caller.equals(item.actorUserId()), item.byPlatform(),
						item.reason(), item.note(), item.createdAt()))
				.toList(), found.more());
	}

	@PostMapping("/messages/{messageId}/remove")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void remove(Authentication authentication, @PathVariable UUID brandId, @PathVariable UUID messageId,
			@RequestBody RemoveRequest request) {
		moderation.remove(moderator(authentication), brandId, messageId, request.reason(), request.note());
	}

	@PostMapping("/messages/{messageId}/release")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void release(Authentication authentication, @PathVariable UUID brandId, @PathVariable UUID messageId,
			@RequestBody NoteRequest request) {
		moderation.release(moderator(authentication), brandId, messageId, request.note());
	}

	@PostMapping("/messages/{messageId}/close-reports")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void closeReports(Authentication authentication, @PathVariable UUID brandId, @PathVariable UUID messageId,
			@RequestBody NoteRequest request) {
		moderation.closeReports(moderator(authentication), brandId, messageId, request.note());
	}

	@PostMapping("/messages/{messageId}/mute-author")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void mute(Authentication authentication, @PathVariable UUID brandId, @PathVariable UUID messageId,
			@RequestBody RestrictRequest request) {
		moderation.restrict(moderator(authentication), brandId, messageId, RestrictionKind.MUTE, request.reason(),
				request.note(), request.hours(), false);
	}

	@PostMapping("/messages/{messageId}/ban-author")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void ban(Authentication authentication, @PathVariable UUID brandId, @PathVariable UUID messageId,
			@RequestBody RestrictRequest request) {
		moderation.restrict(moderator(authentication), brandId, messageId, RestrictionKind.BAN, request.reason(),
				request.note(), request.hours(), false);
	}

	@PostMapping("/restrictions/{restrictionId}/lift")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void lift(Authentication authentication, @PathVariable UUID brandId, @PathVariable UUID restrictionId,
			@RequestBody NoteRequest request) {
		moderation.lift(moderator(authentication), brandId, restrictionId, request.note());
	}

	@PutMapping("/slow-mode")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void slowMode(Authentication authentication, @PathVariable UUID brandId,
			@RequestBody SlowModeRequest request) {
		moderation.slowMode(moderator(authentication), brandId, request.on());
	}

	private static Moderator moderator(Authentication authentication) {
		return new Moderator(CollectorActor.userId(authentication), false, false);
	}
}
