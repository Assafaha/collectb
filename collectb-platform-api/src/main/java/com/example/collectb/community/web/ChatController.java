package com.example.collectb.community.web;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.collector.service.CollectorActor;
import com.example.collectb.collector.service.NicknameService;
import com.example.collectb.collector.service.NicknameService.PublicName;
import com.example.collectb.community.service.ChatAccessDeniedException;
import com.example.collectb.community.service.ChatBlockService;
import com.example.collectb.community.service.ChatBlockService.Block;
import com.example.collectb.community.service.ChatBrandPolicy.BrandRoom;
import com.example.collectb.community.service.ChatMessageNotFoundException;
import com.example.collectb.community.service.ChatMessageService;
import com.example.collectb.community.service.ChatMessageService.Message;
import com.example.collectb.community.service.ChatMessageService.Page;
import com.example.collectb.community.service.ChatMessageService.Posted;
import com.example.collectb.community.service.ChatRefusedException;
import com.example.collectb.community.service.ChatRefusedException.Reason;
import com.example.collectb.community.service.ChatReportService;
import com.example.collectb.community.service.ChatRoomNotFoundException;
import com.example.collectb.community.service.ChatRoomService;
import com.example.collectb.community.service.ReportReason;
import com.example.collectb.web.RequestRateLimiter;

/**
 * Brand chat rooms for collectors (CM-00). Not under /api/v1/brands: GET is open to everybody there. The endpoints exist
 * only where the community is switched on, which production must not do before the checks in community-chat.md are done.
 */
@RestController
@RequestMapping("/api/v1/community")
@PreAuthorize("hasAuthority('CHAT:PARTICIPATE')")
@ConditionalOnProperty("collectb.community.enabled")
public class ChatController {

	public record RoomResponse(UUID brandId, String brandName, boolean open) {
	}

	/** @param refusal why the caller cannot write here now; null when they can */
	public record RoomDetailResponse(UUID brandId, String brandName, boolean open, Reason refusal) {
	}

	/** Never who wrote it beyond the nickname: a message is the only handle on its author. A deleted one has no text. */
	public record MessageResponse(UUID messageId, long position, String nickname, boolean formerCollector, boolean mine,
			String text, Instant createdAt, boolean deleted) {
	}

	public record MessagesResponse(List<MessageResponse> items, long cursor, boolean more) {
	}

	public record PostRequest(UUID clientMessageId, String text) {
	}

	public record RulesRequest(int version) {
	}

	public record ReportRequest(ReportReason reason) {
	}

	/** @param nickname the name they have now; null when their account is closed */
	public record BlockResponse(UUID blockId, String nickname) {
	}

	public record BlocksResponse(List<BlockResponse> items) {
	}

	public record RoomsResponse(List<RoomResponse> items) {
	}

	private final ChatRoomService rooms;
	private final ChatMessageService messages;
	private final ChatReportService reports;
	private final ChatBlockService blocks;
	private final NicknameService nicknames;
	/** For everything that writes. Counts refused messages and repeated deletes too, which the limits on messages do not. */
	private final RequestRateLimiter limiter = new RequestRateLimiter(60);

	public ChatController(ChatRoomService rooms, ChatMessageService messages, ChatReportService reports,
			ChatBlockService blocks, NicknameService nicknames) {
		this.rooms = rooms;
		this.messages = messages;
		this.reports = reports;
		this.blocks = blocks;
		this.nicknames = nicknames;
	}

	@GetMapping("/rooms")
	public RoomsResponse rooms(Authentication authentication) {
		return new RoomsResponse(
				rooms.rooms(CollectorActor.userId(authentication)).stream().map(ChatController::response).toList());
	}

	@GetMapping("/rooms/{brandId}")
	public RoomDetailResponse room(Authentication authentication, @PathVariable UUID brandId) {
		UUID userId = CollectorActor.userId(authentication);
		BrandRoom room = rooms.room(userId, brandId);
		return new RoomDetailResponse(room.brandId(), room.brandName(), room.open(),
				messages.refusal(userId, brandId).orElse(null));
	}

	/** Without {@code since}: the newest messages, or those before a position. With it: everything that changed. */
	@GetMapping("/rooms/{brandId}/messages")
	public MessagesResponse messages(Authentication authentication, @PathVariable UUID brandId,
			@RequestParam(required = false) Long before, @RequestParam(required = false) Long since) {
		UUID userId = CollectorActor.userId(authentication);
		return response(since == null ? messages.history(userId, brandId, before)
				: messages.changes(userId, brandId, since));
	}

	/** 201 for a new message, 200 when the client's message id was used before for the same text. */
	@PostMapping("/rooms/{brandId}/messages")
	public ResponseEntity<MessageResponse> post(Authentication authentication, @PathVariable UUID brandId,
			@RequestBody PostRequest request) {
		if (request.clientMessageId() == null) {
			return ResponseEntity.badRequest().build();
		}
		Posted posted = messages.post(writer(authentication), brandId, request.clientMessageId(),
				request.text());
		return ResponseEntity.status(posted.replayed() ? HttpStatus.OK : HttpStatus.CREATED)
				.body(response(List.of(posted.message())).getFirst());
	}

	@DeleteMapping("/rooms/{brandId}/messages/{messageId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void delete(Authentication authentication, @PathVariable UUID brandId, @PathVariable UUID messageId) {
		messages.deleteOwn(writer(authentication), brandId, messageId);
	}

	/** The same answer whether or not it hides the message, so that nobody learns how many others reported it. */
	@PostMapping("/rooms/{brandId}/messages/{messageId}/report")
	public ResponseEntity<Void> report(Authentication authentication, @PathVariable UUID brandId,
			@PathVariable UUID messageId, @RequestBody ReportRequest request) {
		if (request.reason() == null) {
			return ResponseEntity.badRequest().build();
		}
		reports.report(writer(authentication), brandId, messageId, request.reason());
		return ResponseEntity.noContent().build();
	}

	@PostMapping("/rooms/{brandId}/messages/{messageId}/block-author")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void blockAuthor(Authentication authentication, @PathVariable UUID brandId, @PathVariable UUID messageId) {
		blocks.blockAuthor(writer(authentication), brandId, messageId);
	}

	@GetMapping("/me/blocks")
	public BlocksResponse blocks(Authentication authentication) {
		List<Block> found = blocks.blocks(CollectorActor.userId(authentication));
		Map<UUID, PublicName> names = nicknames
				.publicNames(found.stream().map(Block::blockedCollectorId).collect(Collectors.toSet()));
		return new BlocksResponse(found.stream().map(block -> {
			PublicName name = names.get(block.blockedCollectorId());
			return new BlockResponse(block.blockId(), name == null || name.closed() ? null : name.nickname());
		}).toList());
	}

	@DeleteMapping("/me/blocks/{blockId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void unblock(Authentication authentication, @PathVariable UUID blockId) {
		blocks.unblock(writer(authentication), blockId);
	}

	@PostMapping("/me/rules")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void acceptRules(Authentication authentication, @RequestBody RulesRequest request) {
		messages.acceptRules(CollectorActor.userId(authentication), request.version());
	}

	private UUID writer(Authentication authentication) {
		UUID userId = CollectorActor.userId(authentication);
		if (!limiter.allow(userId)) {
			throw new ChatRefusedException(Reason.TOO_MANY);
		}
		return userId;
	}

	private MessagesResponse response(Page page) {
		return new MessagesResponse(response(page.items()), page.cursor(), page.more());
	}

	private List<MessageResponse> response(List<Message> items) {
		Map<UUID, PublicName> names = nicknames.publicNames(items.stream().filter(message -> !message.deleted())
				.map(Message::authorCollectorId).filter(Objects::nonNull).collect(Collectors.toSet()));
		return items.stream().map(message -> {
			if (message.deleted()) {
				return new MessageResponse(message.messageId(), message.position(), null, false, message.mine(), null,
						message.createdAt(), true);
			}
			PublicName name = message.authorCollectorId() == null ? null : names.get(message.authorCollectorId());
			boolean former = name == null || name.closed();
			return new MessageResponse(message.messageId(), message.position(), former ? null : name.nickname(), former,
					message.mine(), message.body(), message.createdAt(), false);
		}).toList();
	}

	private static RoomResponse response(BrandRoom room) {
		return new RoomResponse(room.brandId(), room.brandName(), room.open());
	}

	/** The reason is about the caller only, so the portal can say what is wrong. */
	@ExceptionHandler
	public ResponseEntity<Map<String, String>> denied(ChatAccessDeniedException ex) {
		return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("reason", ex.getReason().name()));
	}

	@ExceptionHandler
	public ResponseEntity<Map<String, String>> refused(ChatRefusedException ex) {
		HttpStatus status = switch (ex.getReason()) {
			case EMPTY, TOO_LONG, BAD_CHARACTERS, CONTACT_DETAILS, BLOCKED_WORD -> HttpStatus.BAD_REQUEST;
			case TOO_FAST, TOO_MANY -> HttpStatus.TOO_MANY_REQUESTS;
			case ROOM_READ_ONLY, BIRTH_DATE_MISSING, NICKNAME_MISSING, RULES_NOT_ACCEPTED, ID_REUSED, RULES_CHANGED ->
				HttpStatus.CONFLICT;
		};
		return ResponseEntity.status(status).body(Map.of("reason", ex.getReason().name()));
	}

	@ExceptionHandler
	public ResponseEntity<String> noMessage(ChatMessageNotFoundException ex) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ex.getMessage());
	}

	@ExceptionHandler
	public ResponseEntity<String> noRoom(ChatRoomNotFoundException ex) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ex.getMessage());
	}
}
