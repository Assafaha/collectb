package com.example.collectb.community.web;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.example.collectb.collector.service.CollectorActor;
import com.example.collectb.community.service.ChatAccessDeniedException;
import com.example.collectb.community.service.ChatBrandPolicy.BrandRoom;
import com.example.collectb.community.service.ChatRoomNotFoundException;
import com.example.collectb.community.service.ChatRoomService;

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

	public record RoomsResponse(List<RoomResponse> items) {
	}

	private final ChatRoomService rooms;

	public ChatController(ChatRoomService rooms) {
		this.rooms = rooms;
	}

	@GetMapping("/rooms")
	public RoomsResponse rooms(Authentication authentication) {
		return new RoomsResponse(
				rooms.rooms(CollectorActor.userId(authentication)).stream().map(ChatController::response).toList());
	}

	@GetMapping("/rooms/{brandId}")
	public RoomResponse room(Authentication authentication, @PathVariable UUID brandId) {
		return response(rooms.room(CollectorActor.userId(authentication), brandId));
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
	public ResponseEntity<String> noRoom(ChatRoomNotFoundException ex) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ex.getMessage());
	}
}
