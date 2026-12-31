package com.example.collectb.audit;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import com.example.collectb.audit.model.AuditAction;
import com.example.collectb.audit.model.AuditEntry;
import com.example.collectb.audit.model.AuditState;
import com.example.collectb.audit.service.AuditReader;

/**
 * The audit log for platform staff (E-05), read-only. The log holds all brands, so the permission alone is not enough:
 * the reader also needs a role that applies to the whole platform. Every read is recorded itself.
 *
 * <p>The list leaves out the IP address and the browser; they are shown for one entry at a time. People appear as ids.
 */
@RestController
@RequestMapping("/api/v1/audit-events")
@PreAuthorize("hasAuthority('AUDIT_EVENT:READ') and @brandScopeAuthorizationService.hasPlatformScope(authentication)")
public class AuditEventController {

	private static final int MAX_SIZE = 100;
	/** What an entry can hold (AuditValues), so anything else cannot be found and is refused. */
	private static final Pattern VALUE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}");

	public record AuditEventResponse(UUID id, Instant occurredAt, String action, String outcome, String actorType,
			String actorId, String objectType, String objectId, UUID brandId, UUID correlationId,
			Map<String, List<String>> before, Map<String, List<String>> after) {

		static AuditEventResponse from(AuditEntry entry) {
			return new AuditEventResponse(entry.id(), entry.occurredAt(), entry.action(), entry.outcome(),
					entry.actorType(), entry.actorId(), entry.objectType(), entry.objectId(), entry.brandId(),
					entry.correlationId(), entry.before(), entry.after());
		}
	}

	/** {@code nextCursor} is null on the last page; otherwise it is passed on as {@code cursor}. */
	public record AuditEventsResponse(List<AuditEventResponse> items, String nextCursor) {
	}

	/** {@code userAgent} is whatever the caller's program sent: show it as text only. */
	public record AuditEventDetailResponse(AuditEventResponse event, String sourceIp, String userAgent) {
	}

	private final AuditReader reader;
	private final PrivilegedReads reads;

	AuditEventController(AuditReader reader, PrivilegedReads reads) {
		this.reader = reader;
		this.reads = reads;
	}

	@GetMapping
	public AuditEventsResponse list(Authentication authentication, @RequestParam(required = false) String actorId,
			@RequestParam(required = false) String objectType, @RequestParam(required = false) String objectId,
			@RequestParam(required = false) AuditAction action, @RequestParam(required = false) Instant from,
			@RequestParam(required = false) Instant to, @RequestParam(required = false) String cursor,
			@RequestParam(defaultValue = "50") int size) {
		if (size < 1 || size > MAX_SIZE) {
			throw new IllegalArgumentException("size must be between 1 and " + MAX_SIZE);
		}
		if (objectId != null && objectType == null) {
			throw new IllegalArgumentException("objectId needs objectType");
		}
		AuditReader.Filter filter = new AuditReader.Filter(value(actorId, "actorId"), value(objectType, "objectType"),
				value(objectId, "objectId"), action, time(from, "from"), time(to, "to"));
		AuditReader.Position after = position(cursor);
		reads.auditLog(null, searched(filter), authentication);
		AuditReader.Page page = reader.find(filter, after, size);
		return new AuditEventsResponse(page.items().stream().map(AuditEventResponse::from).toList(),
				page.next() == null ? null : page.next().occurredAt() + "_" + page.next().id());
	}

	@GetMapping("/{id}")
	public ResponseEntity<AuditEventDetailResponse> get(Authentication authentication, @PathVariable UUID id) {
		reads.auditLog(id, null, authentication);
		return ResponseEntity.of(reader.get(id).map(
				entry -> new AuditEventDetailResponse(AuditEventResponse.from(entry), entry.sourceIp(), entry.userAgent())));
	}

	/** What was looked for goes into the record of the read; null when it was everything. */
	private static AuditState searched(AuditReader.Filter filter) {
		AuditState state = null;
		state = and(state, "actorId", filter.actorId());
		state = and(state, "objectType", filter.objectType());
		state = and(state, "objectId", filter.objectId());
		state = and(state, "action", filter.action());
		state = and(state, "from", filter.from());
		return and(state, "to", filter.to());
	}

	private static AuditState and(AuditState state, String name, Object value) {
		if (value == null) {
			return state;
		}
		return state == null ? AuditState.of(name, value.toString()) : state.and(name, value.toString());
	}

	private static String value(String value, String name) {
		if (value != null && !VALUE.matcher(value).matches()) {
			throw new IllegalArgumentException(name + " is not valid");
		}
		return value;
	}

	/** Keeps far-away years out: the database and the record of the read cannot hold them. */
	private static Instant time(Instant time, String name) {
		if (time != null && (time.isBefore(Instant.EPOCH) || time.isAfter(Instant.parse("9999-12-31T00:00:00Z")))) {
			throw new IllegalArgumentException(name + " is not valid");
		}
		return time;
	}

	private static AuditReader.Position position(String cursor) {
		if (cursor == null) {
			return null;
		}
		try {
			String[] parts = cursor.split("_", 2);
			return new AuditReader.Position(time(Instant.parse(parts[0]), "cursor"), UUID.fromString(parts[1]));
		}
		catch (RuntimeException ex) {
			throw new IllegalArgumentException("cursor is not valid");
		}
	}

	@ExceptionHandler(IllegalArgumentException.class)
	public ResponseEntity<String> handleInvalid(IllegalArgumentException ex) {
		return badRequest(ex.getMessage());
	}

	/**
	 * A value of the wrong type. Without this the handler above would get the cause, whose message repeats what was
	 * typed: a link with markup in it would then run in the browser of whoever follows it.
	 */
	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	public ResponseEntity<String> handleMismatch(MethodArgumentTypeMismatchException ex) {
		return badRequest(ex.getName() + " is not valid");
	}

	/** Always plain text, also for a browser that asks for HTML. */
	private static ResponseEntity<String> badRequest(String message) {
		return ResponseEntity.badRequest().contentType(MediaType.TEXT_PLAIN).body(message);
	}
}
