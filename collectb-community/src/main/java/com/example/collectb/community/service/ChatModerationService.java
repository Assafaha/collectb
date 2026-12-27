package com.example.collectb.community.service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.community.service.ModerationRefusedException.Reason;

/**
 * What moderators decide (CM-06). Decisions on a message take the room's lock, those on a person their chat_participant
 * row, as in {@link ChatMessageService}: nothing can be posted after a ban. A brand never learns that a message was
 * reported as a threat or for child safety; to its moderators such a message looks as if it was decided already.
 */
@Service
public class ChatModerationService {

	static final int MAX_NOTE = 500;
	static final int MAX_MUTE_HOURS = 30 * 24;
	static final int MAX_BAN_HOURS = 365 * 24;

	/** Reports that are for the platform only. */
	static final String FOR_PLATFORM = "('THREAT', 'CHILD_SAFETY', 'NICKNAME')";
	static final String URGENT = "('THREAT', 'CHILD_SAFETY')";

	private record Target(UUID brandId, UUID author) {
	}

	private record Restriction(UUID collectorId, UUID brandId, boolean byPlatform, UUID messageId) {
	}

	private final JdbcTemplate jdbc;
	private final ChatRoomService rooms;

	public ChatModerationService(JdbcTemplate jdbc, ChatRoomService rooms) {
		this.jdbc = jdbc;
		this.rooms = rooms;
	}

	/** Takes a message away for good. {@code brandId} may be null for the platform, here and below. */
	@Transactional
	public void remove(Moderator moderator, UUID brandId, UUID messageId, ReportReason reason, String note) {
		requireReason(reason);
		Target target = target(moderator, brandId, messageId);
		String state = lockedState(moderator, target, messageId);
		if (!state.equals("VISIBLE") && !state.equals("HELD")) {
			throw new ModerationRefusedException(Reason.ALREADY_DECIDED);
		}
		requireNotOverruled(moderator, messageId, "('RESTORE')");
		UUID action = record(ModerationAction.REMOVE, moderator, target.brandId(), messageId, target.author(), reason,
				note);
		closeReports(messageId, action, moderator.platform());
		if (state.equals("VISIBLE")) {
			change(target.brandId(), messageId, "REMOVED");
		}
		else {
			// readers know that it is gone; telling them twice would show that reports had hidden it
			jdbc.update("UPDATE chat_message SET state = 'REMOVED' WHERE message_id = ?", messageId);
		}
	}

	/** Shows a message again that reports had hidden. */
	@Transactional
	public void release(Moderator moderator, UUID brandId, UUID messageId, String note) {
		Target target = target(moderator, brandId, messageId);
		if (!lockedState(moderator, target, messageId).equals("HELD")) {
			throw new ModerationRefusedException(Reason.ALREADY_DECIDED);
		}
		UUID action = record(ModerationAction.RELEASE, moderator, target.brandId(), messageId, target.author(), null,
				note);
		closeReports(messageId, action, moderator.platform());
		change(target.brandId(), messageId, "VISIBLE");
	}

	/** Settles the open reports and leaves the message as it is. A brand settles only those that are for it. */
	@Transactional
	public void closeReports(Moderator moderator, UUID brandId, UUID messageId, String note) {
		Target target = target(moderator, brandId, messageId);
		if (lockedState(moderator, target, messageId).equals("HELD")) {
			throw new ModerationRefusedException(Reason.HIDDEN);
		}
		Integer open = jdbc.queryForObject("SELECT count(*) FROM chat_report WHERE message_id = ? AND action_id IS NULL "
				+ "AND (? OR reason NOT IN " + FOR_PLATFORM + ")", Integer.class, messageId, moderator.platform());
		if (open == 0) {
			throw new ModerationRefusedException(Reason.ALREADY_DECIDED);
		}
		closeReports(messageId, record(ModerationAction.CLOSE_REPORTS, moderator, target.brandId(), messageId,
				target.author(), null, note), moderator.platform());
	}

	/**
	 * Brings back a removed message. Platform only; an open appeal against the removal is thereby won. Reports that only
	 * the platform sees stay open: whoever answers an appeal may not have seen them.
	 */
	@Transactional
	public void restore(Moderator moderator, UUID messageId, String note) {
		requirePlatform(moderator);
		Target target = target(moderator, null, messageId);
		if (!lockedState(moderator, target, messageId).equals("REMOVED")) {
			throw new ModerationRefusedException(Reason.ALREADY_DECIDED);
		}
		UUID action = record(ModerationAction.RESTORE, moderator, target.brandId(), messageId, target.author(), null,
				note);
		closeReports(messageId, action, false);
		change(target.brandId(), messageId, "VISIBLE");
		jdbc.update("UPDATE chat_appeal SET state = 'REVERSED', decided_by_user_id = ?, decided_at = ?, note = ? "
				+ "WHERE state = 'OPEN' AND action_id IN (SELECT action_id FROM chat_moderation_action "
				+ "WHERE message_id = ? AND action = 'REMOVE')", moderator.userId(), now(), note(note), messageId);
	}

	/**
	 * Mutes or bans whoever wrote the message, in its room or, for the platform, in all.
	 *
	 * @param hours how long; a mute always ends, a ban without it lasts until it is lifted
	 */
	@Transactional
	public void restrict(Moderator moderator, UUID brandId, UUID messageId, RestrictionKind kind, ReportReason reason,
			String note, Integer hours, boolean everywhere) {
		requireReason(reason);
		if (hours == null ? kind == RestrictionKind.MUTE
				: hours < 1 || hours > (kind == RestrictionKind.MUTE ? MAX_MUTE_HOURS : MAX_BAN_HOURS)) {
			throw new ModerationRefusedException(Reason.BAD_DURATION);
		}
		if (everywhere) {
			requirePlatform(moderator);
			requireStepUp(moderator);
		}
		Target target = target(moderator, brandId, messageId);
		if (target.author() == null) {
			throw new ModerationRefusedException(Reason.NO_AUTHOR);
		}
		lockParticipant(target.author());
		requireNotOverruled(moderator, messageId, "('RESTORE', 'LIFT', 'APPEAL_REVERSED')");
		// or a brand could lift, restrict again and make the person ask anew each time
		if (!moderator.platform() && jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM chat_appeal p "
				+ "JOIN chat_moderation_action a USING (action_id) WHERE p.state = 'OPEN' AND a.message_id = ? "
				+ "AND a.action IN ('MUTE', 'BAN'))", Boolean.class, messageId)) {
			throw new ModerationRefusedException(Reason.APPEAL_OPEN);
		}
		UUID room = everywhere ? null : target.brandId();
		if (jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM chat_restriction WHERE collector_id = ? AND kind = ? "
				+ "AND brand_id IS NOT DISTINCT FROM ? AND by_platform = ? AND " + ChatRoomService.ACTIVE + ")",
				Boolean.class, target.author(), kind.name(), room, moderator.platform())) {
			throw new ModerationRefusedException(Reason.ALREADY_RESTRICTED);
		}
		UUID action = record(ModerationAction.valueOf(kind.name()), moderator, room, messageId, target.author(), reason,
				note);
		jdbc.update("INSERT INTO chat_restriction (action_id, collector_id, brand_id, kind, by_platform, until) "
				+ "VALUES (?, ?, ?, ?, ?, now() + make_interval(hours => ?::int))", action, target.author(), room,
				kind.name(), moderator.platform(), hours);
	}

	/** Ends a mute or ban early. A brand can end only its own. When the platform does it, an open appeal is won. */
	@Transactional
	public void lift(Moderator moderator, UUID brandId, UUID restrictionId, String note) {
		Restriction found = jdbc.query("SELECT r.*, a.message_id FROM chat_restriction r "
				+ "JOIN chat_moderation_action a USING (action_id) WHERE restriction_id = ?",
				(row, index) -> new Restriction(row.getObject("collector_id", UUID.class),
						row.getObject("brand_id", UUID.class), row.getBoolean("by_platform"),
						row.getObject("message_id", UUID.class)),
				restrictionId).stream()
				.filter(r -> moderator.platform() || !r.byPlatform() && r.brandId().equals(brandId)).findFirst()
				.orElseThrow(ModerationNotFoundException::new);
		if (found.brandId() == null) {
			requireStepUp(moderator);
		}
		lockParticipant(found.collectorId());
		if (jdbc.update("UPDATE chat_restriction SET lifted_at = ? WHERE restriction_id = ? AND "
				+ ChatRoomService.ACTIVE, now(), restrictionId) == 0) {
			throw new ModerationRefusedException(Reason.ALREADY_DECIDED);
		}
		record(ModerationAction.LIFT, moderator, found.brandId(), found.messageId(), found.collectorId(), null, note);
		if (!moderator.platform()) {
			return;
		}
		jdbc.update("UPDATE chat_appeal SET state = 'REVERSED', decided_by_user_id = ?, decided_at = ?, note = ? "
				+ "WHERE state = 'OPEN' AND action_id = (SELECT action_id FROM chat_restriction WHERE restriction_id = ?)",
				moderator.userId(), now(), note(note), restrictionId);
	}

	/** One message every 30 seconds for each person. Setting what is set already changes nothing. */
	@Transactional
	public void slowMode(Moderator moderator, UUID brandId, boolean on) {
		rooms.requireRoom(brandId);
		jdbc.update("INSERT INTO chat_room (brand_id) VALUES (?) ON CONFLICT DO NOTHING", brandId);
		if (jdbc.update("UPDATE chat_room SET slow_mode = ? WHERE brand_id = ? AND slow_mode <> ?", on, brandId,
				on) == 1) {
			record(on ? ModerationAction.SLOW_MODE_ON : ModerationAction.SLOW_MODE_OFF, moderator, brandId, null, null,
					null, null);
		}
	}

	private Target target(Moderator moderator, UUID brandId, UUID messageId) {
		if (!moderator.platform()) {
			rooms.requireRoom(brandId);
		}
		return jdbc.query("SELECT brand_id, author_collector_id FROM chat_message WHERE message_id = ?",
				(row, index) -> new Target(row.getObject("brand_id", UUID.class),
						row.getObject("author_collector_id", UUID.class)),
				messageId).stream().filter(target -> moderator.platform() || target.brandId().equals(brandId))
				.findFirst().orElseThrow(ChatMessageNotFoundException::new);
	}

	/** Locks the room and reads the message's state under the lock, so that the second of two moderators sees the first. */
	private String lockedState(Moderator moderator, Target target, UUID messageId) {
		lockRoom(target.brandId());
		String state = jdbc.queryForObject("SELECT state FROM chat_message WHERE message_id = ?", String.class,
				messageId);
		if (!moderator.platform() && state.equals("HELD") && jdbc.queryForObject(
				"SELECT EXISTS (SELECT 1 FROM chat_report WHERE message_id = ? AND action_id IS NULL AND reason IN "
						+ URGENT + ")", Boolean.class, messageId)) {
			throw new ModerationRefusedException(Reason.ALREADY_DECIDED);
		}
		return state;
	}

	private void closeReports(UUID messageId, UUID action, boolean all) {
		jdbc.update("UPDATE chat_report SET action_id = ? WHERE message_id = ? AND action_id IS NULL "
				+ "AND (? OR reason NOT IN " + FOR_PLATFORM + ")", action, messageId, all);
	}

	private void change(UUID brandId, UUID messageId, String state) {
		Long change = jdbc.queryForObject(
				"UPDATE chat_room SET last_change = last_change + 1 WHERE brand_id = ? RETURNING last_change", Long.class,
				brandId);
		jdbc.update("UPDATE chat_message SET state = ?, change_no = ? WHERE message_id = ?", state, change, messageId);
	}

	void lockRoom(UUID brandId) {
		jdbc.queryForList("SELECT 1 FROM chat_room WHERE brand_id = ? FOR UPDATE", Integer.class, brandId);
	}

	/** The row that posting locks. Somebody restricted before they ever wrote gets one that says no rules accepted. */
	void lockParticipant(UUID collectorId) {
		jdbc.update("INSERT INTO chat_participant (collector_id, rules_version) VALUES (?, 0) ON CONFLICT DO NOTHING",
				collectorId);
		jdbc.queryForList("SELECT 1 FROM chat_participant WHERE collector_id = ? FOR UPDATE", Integer.class, collectorId);
	}

	/** What the platform has undone stays undone, or a brand could silence a critic again and again. */
	private void requireNotOverruled(Moderator moderator, UUID messageId, String undoing) {
		if (!moderator.platform() && jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM chat_moderation_action "
				+ "WHERE message_id = ? AND by_platform AND action IN " + undoing + ")", Boolean.class, messageId)) {
			throw new ModerationRefusedException(Reason.OVERRULED);
		}
	}

	UUID record(ModerationAction action, Moderator moderator, UUID brandId, UUID messageId, UUID collectorId,
			ReportReason reason, String note) {
		return jdbc.queryForObject("""
				INSERT INTO chat_moderation_action (action, brand_id, message_id, collector_id, actor_user_id, by_platform,
					reason, note, created_at)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING action_id
				""", UUID.class, action.name(), brandId, messageId, collectorId, moderator.userId(),
				moderator.platform(), reason == null ? null : reason.name(), note(note), now());
	}

	static void requirePlatform(Moderator moderator) {
		if (!moderator.platform()) {
			throw new IllegalArgumentException("only the platform may do this");
		}
	}

	private static void requireStepUp(Moderator moderator) {
		if (!moderator.steppedUp()) {
			throw new ModerationRefusedException(Reason.STEP_UP_REQUIRED);
		}
	}

	/** A nickname is not a reason to act on a message or to silence its author; it gets its own step (CM-09). */
	private static void requireReason(ReportReason reason) {
		if (reason == null || reason == ReportReason.NICKNAME) {
			throw new ModerationRefusedException(Reason.REASON_MISSING);
		}
	}

	static String note(String note) {
		return text(note, MAX_NOTE).orElse(null);
	}

	/** Without surrounding space; empty when there is nothing left. */
	static Optional<String> text(String text, int max) {
		String stored = text == null ? "" : text.replace("\r\n", "\n").strip();
		if (stored.length() > max || stored.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n')) {
			throw new ModerationRefusedException(Reason.BAD_TEXT);
		}
		return stored.isEmpty() ? Optional.empty() : Optional.of(stored);
	}

	private static Timestamp now() {
		return Timestamp.from(Instant.now());
	}
}
