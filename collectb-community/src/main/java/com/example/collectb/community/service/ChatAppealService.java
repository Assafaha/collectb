package com.example.collectb.community.service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.community.service.ChatModerationQueueService.Items;
import com.example.collectb.community.service.ModerationRefusedException.Reason;

/**
 * What was decided about a collector, and asking the platform to look again (CM-06). Works while they are banned. The
 * message or person is always locked before the appeal, as when a moderator undoes the decision directly.
 */
@Service
public class ChatAppealService {

	static final int MAX_APPEAL = 1000;
	private static final int LIMIT = 100;

	public enum AppealState {
		OPEN, UPHELD, REVERSED
	}

	/**
	 * @param brandId the room, or null for all rooms
	 * @param text what the message said, when it was removed
	 * @param until when a mute or ban ends by itself; null for one that does not, and for a removal
	 * @param inForce not undone and not run out
	 * @param appeal null when nobody asked
	 */
	public record Decision(UUID decisionId, ModerationAction action, UUID brandId, boolean byPlatform,
			ReportReason reason, String text, Instant createdAt, Instant until, boolean inForce, AppealState appeal) {
	}

	/**
	 * For the platform only.
	 *
	 * @param collectorId for looking up the name
	 * @param note the moderator's, not shown to the person
	 */
	public record Appeal(UUID appealId, UUID collectorId, UUID messageId, String messageText, String text,
			Instant createdAt, UUID decidedByUserId, String note, Decision decision) {
	}

	private static final String IN_FORCE = "CASE WHEN a.action = 'REMOVE' THEN m.state = 'REMOVED' "
			+ "AND NOT EXISTS (SELECT 1 FROM chat_moderation_action later WHERE later.message_id = a.message_id "
			+ "AND later.action = 'REMOVE' AND later.action_no > a.action_no) "
			+ "ELSE r.restriction_id IS NOT NULL AND r.lifted_at IS NULL AND (r.until IS NULL OR r.until > now()) END";

	private static final String DECISIONS = "SELECT a.*, m.body, r.restriction_id, r.until, " + IN_FORCE + " AS in_force, "
			+ "p.appeal_id, p.body AS appeal_body, p.state AS appeal_state, p.created_at AS appealed_at "
			+ "FROM chat_moderation_action a LEFT JOIN chat_message m USING (message_id) "
			+ "LEFT JOIN chat_restriction r USING (action_id) LEFT JOIN chat_appeal p USING (action_id) "
			+ "WHERE a.action IN ('REMOVE', 'MUTE', 'BAN') ";

	private final JdbcTemplate jdbc;
	private final ChatRoomService rooms;
	private final ChatModerationService moderation;

	public ChatAppealService(JdbcTemplate jdbc, ChatRoomService rooms, ChatModerationService moderation) {
		this.jdbc = jdbc;
		this.rooms = rooms;
		this.moderation = moderation;
	}

	/** The caller's own, newest first. */
	@Transactional(readOnly = true)
	public List<Decision> decisions(UUID userId) {
		return jdbc.query(DECISIONS + "AND a.collector_id = ? ORDER BY a.action_no DESC LIMIT " + LIMIT,
				(row, index) -> decision(row), rooms.requireReader(userId).collectorId());
	}

	/** Once per decision, and only while it is in force. */
	@Transactional
	public void appeal(UUID userId, UUID decisionId, String text) {
		UUID collector = rooms.requireReader(userId).collectorId();
		String body = ChatModerationService.text(text, MAX_APPEAL)
				.orElseThrow(() -> new ModerationRefusedException(Reason.BAD_TEXT));
		Decision decision = jdbc.query(DECISIONS + "AND a.collector_id = ? AND a.action_id = ?",
				(row, index) -> decision(row), collector, decisionId).stream().findFirst()
				.orElseThrow(ModerationNotFoundException::new);
		if (decision.appeal() != null) {
			throw new ModerationRefusedException(Reason.ALREADY_APPEALED);
		}
		if (!decision.inForce()) {
			throw new ModerationRefusedException(Reason.NOT_IN_FORCE);
		}
		if (jdbc.update("INSERT INTO chat_appeal (action_id, body, created_at) VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
				decisionId, body, Timestamp.from(Instant.now())) == 0) {
			throw new ModerationRefusedException(Reason.ALREADY_APPEALED);
		}
	}

	/** For the platform: what still has to be answered, oldest first. */
	@Transactional(readOnly = true)
	public Items<Appeal> open() {
		return ChatModerationQueueService.items(jdbc.query(DECISIONS + "AND p.state = 'OPEN' ORDER BY p.created_at, p.appeal_id LIMIT "
				+ (ChatModerationQueueService.PAGE + 1),
				(row, index) -> new Appeal(row.getObject("appeal_id", UUID.class),
						row.getObject("collector_id", UUID.class), row.getObject("message_id", UUID.class),
						row.getString("body"), row.getString("appeal_body"), instant(row, "appealed_at"),
						row.getObject("actor_user_id", UUID.class), row.getString("note"), decision(row))));
	}

	/** Platform only. Reversing undoes the decision: the message comes back, or the mute or ban ends. */
	@Transactional
	public void decide(Moderator moderator, UUID appealId, boolean reverse, String note) {
		ChatModerationService.requirePlatform(moderator);
		Found asked = find(appealId);
		boolean removal = asked.decision().action() == ModerationAction.REMOVE;
		if (removal) {
			moderation.lockRoom(asked.decision().brandId());
		}
		else if (asked.collectorId() != null) {
			moderation.lockParticipant(asked.collectorId());
		}
		// again, under the lock: somebody else may have answered or undone it meanwhile
		Found found = find(appealId);
		if (found.decision().appeal() != AppealState.OPEN) {
			throw new ModerationRefusedException(Reason.ALREADY_DECIDED);
		}
		if (reverse && found.decision().inForce()) {
			// these answer the appeal too
			if (removal) {
				moderation.restore(moderator, found.messageId(), note);
			}
			else {
				moderation.lift(moderator, null, found.restrictionId(), note);
			}
			return;
		}
		jdbc.update("UPDATE chat_appeal SET state = ?, decided_by_user_id = ?, decided_at = ?, note = ? "
				+ "WHERE appeal_id = ?", (reverse ? AppealState.REVERSED : AppealState.UPHELD).name(), moderator.userId(),
				Timestamp.from(Instant.now()), ChatModerationService.note(note), appealId);
		moderation.record(reverse ? ModerationAction.APPEAL_REVERSED : ModerationAction.APPEAL_UPHELD, moderator,
				found.decision().brandId(), found.messageId(), found.collectorId(), null, note);
	}

	private record Found(UUID messageId, UUID restrictionId, UUID collectorId, Decision decision) {
	}

	private Found find(UUID appealId) {
		return jdbc.query(DECISIONS + "AND p.appeal_id = ?",
				(row, index) -> new Found(row.getObject("message_id", UUID.class),
						row.getObject("restriction_id", UUID.class), row.getObject("collector_id", UUID.class),
						decision(row)),
				appealId).stream().findFirst().orElseThrow(ModerationNotFoundException::new);
	}

	private static Decision decision(ResultSet row) throws SQLException {
		ModerationAction action = ModerationAction.valueOf(row.getString("action"));
		String appeal = row.getString("appeal_state");
		return new Decision(row.getObject("action_id", UUID.class), action, row.getObject("brand_id", UUID.class),
				row.getBoolean("by_platform"), ReportReason.valueOf(row.getString("reason")),
				action == ModerationAction.REMOVE ? row.getString("body") : null, instant(row, "created_at"),
				instant(row, "until"), row.getBoolean("in_force"), appeal == null ? null : AppealState.valueOf(appeal));
	}

	private static Instant instant(ResultSet row, String column) throws SQLException {
		Timestamp value = row.getTimestamp(column);
		return value == null ? null : value.toInstant();
	}
}
