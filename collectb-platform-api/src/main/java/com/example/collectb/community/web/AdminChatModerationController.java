package com.example.collectb.community.web;

import java.time.Instant;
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
import com.example.collectb.community.service.ChatAppealService;
import com.example.collectb.community.service.ChatAppealService.Appeal;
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
import com.example.collectb.community.web.ModerationRequests.SlowModeRequest;
import com.example.collectb.users.AdminStepUpPolicyAdapter;

/**
 * The platform moderates every room and answers appeals (CM-06). People are named by nickname here too: opening the
 * collector behind a message is a step of its own, which is logged (CM-09).
 */
@RestController
@RequestMapping("/api/v1/admin/community")
@PreAuthorize("hasAuthority('CHAT:MODERATE_ANY')")
@ConditionalOnProperty("collectb.community.enabled")
public class AdminChatModerationController {

	/** @param urgent reported as a threat or for child safety */
	public record ReportResponse(UUID messageId, UUID brandId, String nickname, String text, Instant createdAt,
			String state, boolean urgent, Map<ReportReason, Long> reasons, Instant firstReportedAt) {
	}

	/** @param brandId null for all rooms, here and below */
	public record RestrictionResponse(long no, UUID restrictionId, UUID brandId, String nickname, RestrictionKind kind,
			boolean byPlatform, ReportReason reason, String note, Instant createdAt, Instant until) {
	}

	public record LogResponse(long no, ModerationAction action, UUID brandId, UUID messageId, String text,
			String nickname, UUID actorUserId, boolean byPlatform, ReportReason reason, String note, Instant createdAt) {
	}

	/** @param note the moderator's, which the person has not seen */
	public record AppealResponse(UUID appealId, String nickname, String text, Instant createdAt, ModerationAction action,
			UUID brandId, UUID messageId, String messageText, ReportReason reason, String note, boolean byPlatform,
			UUID decidedByUserId, Instant decidedAt, Instant until, boolean inForce) {
	}

	/** @param everywhere in all rooms, otherwise only in the message's; needs a second factor given just now */
	public record RestrictRequest(ReportReason reason, String note, Integer hours, Boolean everywhere) {

		boolean inAllRooms() {
			return Boolean.TRUE.equals(everywhere);
		}
	}

	private final ChatModerationService moderation;
	private final ChatModerationQueueService queue;
	private final ChatAppealService appeals;
	private final ChatNicknames nicknames;
	private final AdminStepUpPolicyAdapter stepUp;

	public AdminChatModerationController(ChatModerationService moderation, ChatModerationQueueService queue,
			ChatAppealService appeals, ChatNicknames nicknames, AdminStepUpPolicyAdapter stepUp) {
		this.moderation = moderation;
		this.queue = queue;
		this.appeals = appeals;
		this.nicknames = nicknames;
		this.stepUp = stepUp;
	}

	@GetMapping("/reports")
	public Items<ReportResponse> reports() {
		Items<ReportedMessage> found = queue.reports(null);
		Map<UUID, String> names = nicknames.of(found.items().stream().map(ReportedMessage::authorCollectorId).toList());
		return new Items<>(found.items().stream()
				.map(item -> new ReportResponse(item.messageId(), item.brandId(), names.get(item.authorCollectorId()),
						item.text(), item.createdAt(), item.state(), item.urgent(), item.reasons(),
						item.firstReportedAt()))
				.toList(), found.more());
	}

	@GetMapping("/restrictions")
	public Items<RestrictionResponse> restrictions(@RequestParam(required = false) Long before) {
		Items<ActiveRestriction> found = queue.restrictions(null, before);
		Map<UUID, String> names = nicknames.of(found.items().stream().map(ActiveRestriction::collectorId).toList());
		return new Items<>(found.items().stream()
				.map(item -> new RestrictionResponse(item.no(), item.restrictionId(), item.brandId(),
						names.get(item.collectorId()), item.kind(), item.byPlatform(), item.reason(), item.note(),
						item.createdAt(), item.until()))
				.toList(), found.more());
	}

	@GetMapping("/log")
	public Items<LogResponse> log(@RequestParam(required = false) Long before) {
		Items<Entry> found = queue.log(before);
		Map<UUID, String> names = nicknames.of(found.items().stream().map(Entry::collectorId).toList());
		return new Items<>(found.items().stream()
				.map(item -> new LogResponse(item.no(), item.action(), item.brandId(), item.messageId(),
						item.messageText(), names.get(item.collectorId()), item.actorUserId(), item.byPlatform(),
						item.reason(), item.note(), item.createdAt()))
				.toList(), found.more());
	}

	@PostMapping("/messages/{messageId}/remove")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void remove(Authentication authentication, @PathVariable UUID messageId, @RequestBody RemoveRequest request) {
		moderation.remove(moderator(authentication), null, messageId, request.reason(), request.note());
	}

	@PostMapping("/messages/{messageId}/release")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void release(Authentication authentication, @PathVariable UUID messageId, @RequestBody NoteRequest request) {
		moderation.release(moderator(authentication), null, messageId, request.note());
	}

	@PostMapping("/messages/{messageId}/close-reports")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void closeReports(Authentication authentication, @PathVariable UUID messageId,
			@RequestBody NoteRequest request) {
		moderation.closeReports(moderator(authentication), null, messageId, request.note());
	}

	@PostMapping("/messages/{messageId}/restore")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void restore(Authentication authentication, @PathVariable UUID messageId, @RequestBody NoteRequest request) {
		moderation.restore(moderator(authentication), messageId, request.note());
	}

	@PostMapping("/messages/{messageId}/mute-author")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void mute(Authentication authentication, @PathVariable UUID messageId, @RequestBody RestrictRequest request) {
		moderation.restrict(moderator(authentication), null, messageId, RestrictionKind.MUTE, request.reason(),
				request.note(), request.hours(), request.inAllRooms());
	}

	@PostMapping("/messages/{messageId}/ban-author")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void ban(Authentication authentication, @PathVariable UUID messageId, @RequestBody RestrictRequest request) {
		moderation.restrict(moderator(authentication), null, messageId, RestrictionKind.BAN, request.reason(),
				request.note(), request.hours(), request.inAllRooms());
	}

	@PostMapping("/restrictions/{restrictionId}/lift")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void lift(Authentication authentication, @PathVariable UUID restrictionId, @RequestBody NoteRequest request) {
		moderation.lift(moderator(authentication), null, restrictionId, request.note());
	}

	@PutMapping("/rooms/{brandId}/slow-mode")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void slowMode(Authentication authentication, @PathVariable UUID brandId,
			@RequestBody SlowModeRequest request) {
		moderation.slowMode(moderator(authentication), brandId, request.on());
	}

	@GetMapping("/appeals")
	public Items<AppealResponse> appeals() {
		Items<Appeal> found = appeals.open();
		Map<UUID, String> names = nicknames.of(found.items().stream().map(Appeal::collectorId).toList());
		return new Items<>(found.items().stream()
				.map(item -> new AppealResponse(item.appealId(), names.get(item.collectorId()), item.text(),
						item.createdAt(), item.decision().action(), item.decision().brandId(), item.messageId(),
						item.messageText(), item.decision().reason(), item.note(), item.decision().byPlatform(),
						item.decidedByUserId(), item.decision().createdAt(), item.decision().until(),
						item.decision().inForce()))
				.toList(), found.more());
	}

	/** The decision stands. */
	@PostMapping("/appeals/{appealId}/uphold")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void uphold(Authentication authentication, @PathVariable UUID appealId, @RequestBody NoteRequest request) {
		appeals.decide(moderator(authentication), appealId, false, request.note());
	}

	/** The decision is undone. */
	@PostMapping("/appeals/{appealId}/reverse")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void reverse(Authentication authentication, @PathVariable UUID appealId, @RequestBody NoteRequest request) {
		appeals.decide(moderator(authentication), appealId, true, request.note());
	}

	private Moderator moderator(Authentication authentication) {
		return new Moderator(CollectorActor.userId(authentication), true, stepUp.hasRecentStepUp(authentication));
	}
}
