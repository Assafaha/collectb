package com.example.collectb.community.service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.community.service.ChatBrandPolicy.BrandRoom;
import com.example.collectb.community.service.ChatParticipantPolicy.Age;
import com.example.collectb.community.service.ChatParticipantPolicy.Participant;
import com.example.collectb.community.service.ChatRefusedException.Reason;

/**
 * Writing and reading in a room (CM-03). Lock order: the author's chat_participant row, then the room. The first puts one
 * person's posts in turn, so the limits hold across rooms; the second gives numbers in the order of commits.
 */
@Service
public class ChatMessageService {

	/** Raise it when the community rules change, and everybody is asked again. The portal shows the text. */
	public static final int RULES_VERSION = 1;

	static final int PAGE = 50;
	static final Duration BETWEEN_MESSAGES = Duration.ofSeconds(3);
	static final Duration WINDOW = Duration.ofMinutes(5);
	static final int PER_WINDOW = 20;
	static final Duration SLOW_MODE = Duration.ofSeconds(30);

	/** Leaves out whoever the reader blocked. Takes the reader's id as its parameter. */
	private static final String BLOCKED = "EXISTS (SELECT 1 FROM chat_block WHERE blocker_collector_id = ? "
			+ "AND blocked_collector_id = author_collector_id)";

	/**
	 * @param authorCollectorId for looking up the name; must not leave the platform
	 * @param deleted not shown any more: deleted by its author, hidden after reports or removed. Nobody is told which
	 */
	public record Message(UUID messageId, long position, UUID authorCollectorId, boolean mine, String body,
			Instant createdAt, boolean deleted) {
	}

	/** @param cursor what to ask changes from next; @param more whether to ask again at once */
	public record Page(List<Message> items, long cursor, boolean more) {
	}

	public record Posted(Message message, boolean replayed) {
	}

	private record Row(Message message, long changeNo, boolean blocked) {
	}

	private final JdbcTemplate jdbc;
	private final ChatRoomService rooms;
	private final MessageCheck check;

	public ChatMessageService(JdbcTemplate jdbc, ChatRoomService rooms, MessageCheck check) {
		this.jdbc = jdbc;
		this.rooms = rooms;
		this.check = check;
	}

	/** What keeps the caller from writing in this room, most basic first; empty when nothing does. */
	@Transactional(readOnly = true)
	public Optional<Reason> refusal(UUID userId, UUID brandId) {
		Participant participant = rooms.requireVisitor(userId, brandId);
		return refusal(participant, rooms.requireRoom(brandId), acceptedRules(participant.collectorId(), false));
	}

	@Transactional
	public void acceptRules(UUID userId, int version) {
		Participant participant = rooms.requireReader(userId);
		if (version != RULES_VERSION) {
			throw new ChatRefusedException(Reason.RULES_CHANGED);
		}
		jdbc.update("""
				INSERT INTO chat_participant (collector_id, rules_version, rules_accepted_at) VALUES (?, ?, ?)
				ON CONFLICT (collector_id) DO UPDATE
					SET rules_version = excluded.rules_version, rules_accepted_at = excluded.rules_accepted_at
					WHERE chat_participant.rules_version <> excluded.rules_version
				""", participant.collectorId(), version, Timestamp.from(Instant.now()));
	}

	/** Posts once per client message id: a repeat returns the first message, before any limit or check. */
	@Transactional
	public Posted post(UUID userId, UUID brandId, UUID clientMessageId, String text) {
		Participant author = rooms.requireReader(userId);
		BrandRoom room = rooms.requireRoom(brandId);
		int rules = acceptedRules(author.collectorId(), true);
		// after the lock, which every mute and ban takes too: nothing gets in once one is there
		rooms.requireNotBanned(author, brandId);
		Optional<Message> before = jdbc.query("SELECT * FROM chat_message WHERE brand_id = ? "
				+ "AND author_collector_id = ? AND client_message_id = ?", rows(author.collectorId()), brandId,
				author.collectorId(), clientMessageId).stream().findFirst();
		if (before.isPresent()) {
			if (!before.get().body().equals(check.stored(text))) {
				throw new ChatRefusedException(Reason.ID_REUSED);
			}
			return new Posted(before.get(), true);
		}
		refusal(author, room, rules).ifPresent(reason -> {
			throw new ChatRefusedException(reason);
		});
		String body = check.accept(text);
		Instant now = Instant.now();
		requireWithinLimits(author.collectorId(), brandId, now);

		jdbc.update("INSERT INTO chat_room (brand_id) VALUES (?) ON CONFLICT DO NOTHING", brandId);
		Message message = jdbc.queryForObject("""
				WITH room AS (
					UPDATE chat_room SET last_change = last_change + 1, last_position = last_position + 1
					WHERE brand_id = ? RETURNING brand_id, last_change, last_position
				)
				INSERT INTO chat_message (brand_id, author_collector_id, client_message_id, body, position, change_no,
					created_at)
				SELECT brand_id, ?, ?, ?, last_position, last_change, ? FROM room
				RETURNING *
				""", rows(author.collectorId()), brandId, author.collectorId(), clientMessageId, body,
				Timestamp.from(now));
		return new Posted(message, false);
	}

	/** Deletes the caller's own message, also in a room that is read-only by now. Repeating it changes nothing. */
	@Transactional
	public void deleteOwn(UUID userId, UUID brandId, UUID messageId) {
		UUID author = rooms.requireVisitor(userId, brandId).collectorId();
		// the room first, as everywhere: the message's state is read under its lock
		jdbc.queryForList("SELECT 1 FROM chat_room WHERE brand_id = ? FOR UPDATE", Integer.class, brandId);
		String state = jdbc.queryForList("SELECT state FROM chat_message WHERE message_id = ? AND brand_id = ? "
				+ "AND author_collector_id = ?", String.class, messageId, brandId, author).stream().findFirst()
				.orElseThrow(ChatMessageNotFoundException::new);
		Timestamp now = Timestamp.from(Instant.now());
		if (state.equals("VISIBLE")) {
			Long change = jdbc.queryForObject(
					"UPDATE chat_room SET last_change = last_change + 1 WHERE brand_id = ? RETURNING last_change",
					Long.class, brandId);
			jdbc.update("UPDATE chat_message SET state = 'DELETED', deleted_at = ?, change_no = ? WHERE message_id = ?",
					now, change, messageId);
		}
		else if (state.equals("HELD")) {
			// so that a moderator cannot bring back what its author took away. Not a change for readers: a second one
			// would tell that it had been hidden first
			jdbc.update("UPDATE chat_message SET state = 'DELETED', deleted_at = ? WHERE message_id = ?", now, messageId);
		}
	}

	/** The newest messages, or those before a position; oldest first. The cursor is read before the messages. */
	@Transactional(readOnly = true)
	public Page history(UUID userId, UUID brandId, Long before) {
		UUID viewer = rooms.requireVisitor(userId, brandId).collectorId();
		long cursor = jdbc.queryForList("SELECT last_change FROM chat_room WHERE brand_id = ?", Long.class, brandId)
				.stream().findFirst().orElse(0L);
		List<Message> newestFirst = jdbc.query("SELECT * FROM chat_message WHERE brand_id = ? AND state = 'VISIBLE' "
				+ "AND position < ? AND NOT " + BLOCKED + " ORDER BY position DESC LIMIT ?", rows(viewer), brandId,
				before == null ? Long.MAX_VALUE : before, viewer, PAGE + 1);
		boolean more = newestFirst.size() > PAGE;
		List<Message> items = new ArrayList<>(more ? newestFirst.subList(0, PAGE) : newestFirst);
		Collections.reverse(items);
		return new Page(items, cursor, more);
	}

	/**
	 * Every message that is new or changed after {@code since}, in the order it happened. The cursor also passes those
	 * left out because of a block, or the reader would get stuck behind them. That one of theirs is gone is still told:
	 * another open tab may show it.
	 */
	@Transactional(readOnly = true)
	public Page changes(UUID userId, UUID brandId, long since) {
		UUID viewer = rooms.requireVisitor(userId, brandId).collectorId();
		List<Row> found = jdbc.query("SELECT *, " + BLOCKED + " AS blocked FROM chat_message WHERE brand_id = ? "
				+ "AND change_no > ? ORDER BY change_no LIMIT ?", (row, index) -> new Row(message(row, viewer),
						row.getLong("change_no"), row.getBoolean("blocked")), viewer, brandId, since, PAGE + 1);
		boolean more = found.size() > PAGE;
		List<Row> page = more ? found.subList(0, PAGE) : found;
		return new Page(page.stream().filter(row -> !row.blocked() || row.message().deleted()).map(Row::message).toList(),
				page.isEmpty() ? since : page.getLast().changeNo(), more);
	}

	/** 0 when never accepted. With {@code lock} the row stays locked to the end of the transaction. */
	private int acceptedRules(UUID collectorId, boolean lock) {
		return jdbc.queryForList("SELECT rules_version FROM chat_participant WHERE collector_id = ?"
				+ (lock ? " FOR UPDATE" : ""), Integer.class, collectorId).stream().findFirst().orElse(0);
	}

	private Optional<Reason> refusal(Participant participant, BrandRoom room, int acceptedRules) {
		if (!room.open()) {
			return Optional.of(Reason.ROOM_READ_ONLY);
		}
		if (rooms.restricted(participant, room.brandId(), RestrictionKind.MUTE)) {
			return Optional.of(Reason.MUTED);
		}
		if (participant.age() != Age.OLD_ENOUGH) {
			return Optional.of(Reason.BIRTH_DATE_MISSING);
		}
		if (!participant.hasNickname()) {
			return Optional.of(Reason.NICKNAME_MISSING);
		}
		return acceptedRules < RULES_VERSION ? Optional.of(Reason.RULES_NOT_ACCEPTED) : Optional.empty();
	}

	/** Deleted messages count too, or deleting would be a way around the limits. */
	private void requireWithinLimits(UUID collectorId, UUID brandId, Instant now) {
		List<Timestamp> recent = jdbc.queryForList("SELECT created_at FROM chat_message WHERE author_collector_id = ? "
				+ "AND created_at > ? ORDER BY created_at DESC LIMIT ?", Timestamp.class, collectorId,
				Timestamp.from(now.minus(WINDOW)), PER_WINDOW);
		if (!recent.isEmpty() && recent.getFirst().toInstant().isAfter(now.minus(BETWEEN_MESSAGES))) {
			throw new ChatRefusedException(Reason.TOO_FAST);
		}
		if (recent.size() >= PER_WINDOW) {
			throw new ChatRefusedException(Reason.TOO_MANY);
		}
		if (jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM chat_room JOIN chat_message USING (brand_id) "
				+ "WHERE brand_id = ? AND slow_mode AND author_collector_id = ? AND chat_message.created_at > ?)",
				Boolean.class, brandId, collectorId, Timestamp.from(now.minus(SLOW_MODE)))) {
			throw new ChatRefusedException(Reason.SLOW_MODE);
		}
	}

	private static RowMapper<Message> rows(UUID viewer) {
		return (row, index) -> message(row, viewer);
	}

	private static Message message(ResultSet row, UUID viewer) throws SQLException {
		UUID author = row.getObject("author_collector_id", UUID.class);
		return new Message(row.getObject("message_id", UUID.class), row.getLong("position"), author,
				viewer.equals(author), row.getString("body"), row.getTimestamp("created_at").toInstant(),
				!"VISIBLE".equals(row.getString("state")));
	}
}
