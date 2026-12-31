package com.example.collectb.community.service;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.community.service.ChatParticipantPolicy.Participant;

/** Reporting a message (CM-05), and hiding it from everybody until a moderator has looked at it. */
@Service
public class ChatReportService {

	private static final Logger LOG = LoggerFactory.getLogger(ChatReportService.class);

	/** Ordinary reports, each from another collector, that hide a message. */
	static final int HIDE_AFTER = 3;
	/** One person's urgent reports in a day that hide a message by themselves; more would let them silence a room. */
	static final int URGENT_PER_DAY = 5;

	private final JdbcTemplate jdbc;
	private final ChatRoomService rooms;

	public ChatReportService(JdbcTemplate jdbc, ChatRoomService rooms) {
		this.jdbc = jdbc;
		this.rooms = rooms;
	}

	/**
	 * One report per person and message; a later one corrects the reason, but never makes an urgent one ordinary. A
	 * message its author deleted a moment ago can still be reported: its text is kept, and it may matter. Once a moderator
	 * has decided, sending the same report again changes nothing; only making it urgent opens it again, once.
	 */
	@Transactional
	public void report(UUID userId, UUID brandId, UUID messageId, ReportReason reason) {
		Participant reporter = rooms.requireVisitor(userId, brandId);
		// one person's reports in turn, in whatever rooms, so that the daily limit holds; always before the room's lock
		jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", (RowCallbackHandler) row -> {
		}, "chat-report:" + reporter.collectorId());
		// as for every change to a message: the room, so that reports sent together are counted in turn
		jdbc.queryForList("SELECT 1 FROM chat_room WHERE brand_id = ? FOR UPDATE", Integer.class, brandId);
		String state = jdbc.queryForList("SELECT state FROM chat_message WHERE message_id = ? AND brand_id = ? "
				+ "AND author_collector_id IS DISTINCT FROM ?", String.class, messageId, brandId,
				reporter.collectorId()).stream().findFirst().orElseThrow(ChatMessageNotFoundException::new);
		Optional<ReportReason> earlier = jdbc.queryForList("SELECT reason FROM chat_report WHERE message_id = ? "
				+ "AND reporter_collector_id = ?", String.class, messageId, reporter.collectorId()).stream()
				.map(ReportReason::valueOf).findFirst();
		boolean urgentBefore = earlier.filter(ReportReason::urgent).isPresent();
		ReportReason kept = urgentBefore && !reason.urgent() ? earlier.get() : reason;
		Timestamp now = Timestamp.from(Instant.now());
		jdbc.update("""
				INSERT INTO chat_report (message_id, reporter_collector_id, reason, counts, created_at, urgent_at)
				VALUES (?, ?, ?, ?, ?, ?)
				ON CONFLICT (message_id, reporter_collector_id) DO UPDATE
					SET reason = excluded.reason, counts = excluded.counts,
						urgent_at = COALESCE(excluded.urgent_at, chat_report.urgent_at),
						action_id = CASE WHEN ? THEN NULL ELSE chat_report.action_id END
				""", messageId, reporter.collectorId(), kept.name(), reporter.established(), now,
				reason.urgent() ? now : null, reason.urgent() && !urgentBefore);
		if (reason.urgent() && !urgentBefore) {
			// until the platform's queue exists (CM-09) this line is the only sign of it; never the text or the people,
			// and once per report, so that nobody can bury the others
			LOG.warn("Urgent community report ({}) on message {}", reason, messageId);
		}
		if (state.equals("VISIBLE") && isOpen(messageId, reporter)
				&& (hidesAlone(reporter, reason) || enoughReports(messageId))) {
			Long change = jdbc.queryForObject(
					"UPDATE chat_room SET last_change = last_change + 1 WHERE brand_id = ? RETURNING last_change",
					Long.class, brandId);
			jdbc.update("UPDATE chat_message SET state = 'HELD', change_no = ? WHERE message_id = ?", change, messageId);
		}
	}

	/** Counts when a report was last sent as urgent, or old reports could be turned into any number of urgent ones. */
	private boolean hidesAlone(Participant reporter, ReportReason reason) {
		return reason.urgent() && reporter.established() && jdbc.queryForObject(
				"SELECT count(*) FROM chat_report WHERE reporter_collector_id = ? AND urgent_at > ?", Integer.class,
				reporter.collectorId(), Timestamp.from(Instant.now().minus(Duration.ofDays(1)))) <= URGENT_PER_DAY;
	}

	private boolean isOpen(UUID messageId, Participant reporter) {
		return jdbc.queryForObject("SELECT action_id IS NULL FROM chat_report WHERE message_id = ? "
				+ "AND reporter_collector_id = ?", Boolean.class, messageId, reporter.collectorId());
	}

	/** Those a moderator has dealt with no longer count. */
	private boolean enoughReports(UUID messageId) {
		return jdbc.queryForObject("SELECT count(*) FROM chat_report WHERE message_id = ? AND counts "
				+ "AND action_id IS NULL AND reason <> 'NICKNAME'", Integer.class, messageId) >= HIDE_AFTER;
	}
}
