package com.example.collectb.community.web;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.example.collectb.community.service.ChatAccessDeniedException;
import com.example.collectb.community.service.ChatMessageNotFoundException;
import com.example.collectb.community.service.ChatRefusedException;
import com.example.collectb.community.service.ChatRoomNotFoundException;
import com.example.collectb.community.service.ModerationNotFoundException;
import com.example.collectb.community.service.ModerationRefusedException;

/** One answer to each refusal in all community endpoints. A reason is about the caller only, so a portal can explain it. */
@RestControllerAdvice(assignableTypes = { ChatController.class, ChatDecisionController.class,
		ChatModerationController.class, AdminChatModerationController.class })
class ChatErrors {

	@ExceptionHandler
	ResponseEntity<Map<String, String>> denied(ChatAccessDeniedException ex) {
		return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("reason", ex.getReason().name()));
	}

	@ExceptionHandler
	ResponseEntity<Map<String, String>> refused(ChatRefusedException ex) {
		HttpStatus status = switch (ex.getReason()) {
			case EMPTY, TOO_LONG, BAD_CHARACTERS, CONTACT_DETAILS, BLOCKED_WORD -> HttpStatus.BAD_REQUEST;
			case TOO_FAST, TOO_MANY, SLOW_MODE -> HttpStatus.TOO_MANY_REQUESTS;
			case ROOM_READ_ONLY, MUTED, BIRTH_DATE_MISSING, NICKNAME_MISSING, RULES_NOT_ACCEPTED, ID_REUSED,
					RULES_CHANGED ->
				HttpStatus.CONFLICT;
		};
		return ResponseEntity.status(status).body(Map.of("reason", ex.getReason().name()));
	}

	@ExceptionHandler
	ResponseEntity<Map<String, String>> refused(ModerationRefusedException ex) {
		HttpStatus status = switch (ex.getReason()) {
			case REASON_MISSING, BAD_TEXT, BAD_DURATION -> HttpStatus.BAD_REQUEST;
			case STEP_UP_REQUIRED -> HttpStatus.FORBIDDEN;
			case ALREADY_DECIDED, HIDDEN, OVERRULED, APPEAL_OPEN, ALREADY_RESTRICTED, NO_AUTHOR, ALREADY_APPEALED,
					NOT_IN_FORCE ->
				HttpStatus.CONFLICT;
		};
		return ResponseEntity.status(status).body(Map.of("reason", ex.getReason().name()));
	}

	@ExceptionHandler({ ChatMessageNotFoundException.class, ChatRoomNotFoundException.class,
			ModerationNotFoundException.class })
	ResponseEntity<String> notFound(RuntimeException ex) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ex.getMessage());
	}
}
