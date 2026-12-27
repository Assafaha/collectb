package com.example.collectb.community.service;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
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
	 * message its author deleted a moment ago can still be reported: its text is kept, and it may matter.
	 */
	@Transactional
	public void report(UUID userId, UUID brandId, UUID messageId, ReportReason reason) {
		Participant reporter = rooms.requireReader(userId);
		rooms.requireRoom(brandId);
		// as for every change to a message: the room first, so that reports sent together are counted in turn
		jdbc.queryForList("SELECT 1 FROM chat_room WHERE brand_id = ? FOR UPDATE", Integer.class, brandId);
		String state = jdbc.queryForList("SELECT state FROM chat_message WHERE message_id = ? AND brand_id = ? "
				+ "AND author_collector_id IS DISTINCT FROM ?", String.class, messageId, brandId,
				reporter.collectorId()).stream().findFirst().orElseThrow(ChatMessageNotFoundException::new);
		Instant now = Instant.now();
		jdbc.update("""
				INSERT INTO chat_report (message_id, reporter_collector_id, reason, counts, created_at)
				VALUES (?, ?, ?, ?, ?)
				ON CONFLICT (message_id, reporter_collector_id) DO UPDATE
					SET counts = excluded.counts, reason = CASE
						WHEN chat_report.reason IN ('THREAT', 'CHILD_SAFETY') AND NOT ? THEN chat_report.reason
						ELSE excluded.reason END
				""", messageId, reporter.collectorId(), reason.name(), reporter.established(), Timestamp.from(now),
				reason.urgent());
		if (reason.urgent()) {
			// until the platform's queue exists (CM-09) this line is the only sign of it; never the text or the people
			LOG.warn("Urgent community report ({}) on message {}", reason, messageId);
		}
		if (state.equals("VISIBLE") && (hidesAlone(reporter, reason, now) || enoughReports(messageId))) {
			Long change = jdbc.queryForObject(
					"UPDATE chat_room SET last_change = last_change + 1 WHERE brand_id = ? RETURNING last_change",
					Long.class, brandId);
			jdbc.update("UPDATE chat_message SET state = 'HELD', change_no = ? WHERE message_id = ?", change, messageId);
		}
	}

	private boolean hidesAlone(Participant reporter, ReportReason reason, Instant now) {
		return reason.urgent() && reporter.established() && jdbc.queryForObject(
				"SELECT count(*) FROM chat_report WHERE reporter_collector_id = ? AND created_at > ? "
						+ "AND reason IN ('THREAT', 'CHILD_SAFETY')",
				Integer.class, reporter.collectorId(), Timestamp.from(now.minus(Duration.ofDays(1)))) <= URGENT_PER_DAY;
	}

	private boolean enoughReports(UUID messageId) {
		return jdbc.queryForObject("SELECT count(*) FROM chat_report WHERE message_id = ? AND counts "
				+ "AND reason <> 'NICKNAME'", Integer.class, messageId) >= HIDE_AFTER;
	}
}
