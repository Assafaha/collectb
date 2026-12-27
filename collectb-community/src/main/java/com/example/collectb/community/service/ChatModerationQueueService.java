package com.example.collectb.community.service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What moderators see (CM-06): open reports, who is muted or banned, and the log. With a brand it is that brand's view,
 * which leaves out everything that is for the platform only; without one it is the platform's.
 */
@Service
public class ChatModerationQueueService {

	static final int PAGE = 100;

	public record Items<T>(List<T> items, boolean more) {
	}

	/** @param authorCollectorId for looking up the name; must not leave the platform */
	public record ReportedMessage(UUID messageId, UUID brandId, UUID authorCollectorId, String text, Instant createdAt,
			String state, boolean urgent, Map<ReportReason, Long> reasons, Instant firstReportedAt) {
	}

	/** @param no what to ask older ones with; @param collectorId for looking up the name; must not leave the platform */
	public record ActiveRestriction(long no, UUID restrictionId, UUID collectorId, UUID brandId, RestrictionKind kind,
			boolean byPlatform, ReportReason reason, String note, Instant createdAt, Instant until) {
	}

	/** @param no what to ask older entries with; @param collectorId whom it is about, for looking up the name */
	public record Entry(long no, ModerationAction action, UUID brandId, UUID messageId, String messageText,
			UUID collectorId, UUID actorUserId, boolean byPlatform, ReportReason reason, String note, Instant createdAt) {
	}

	private final JdbcTemplate jdbc;
	private final ChatRoomService rooms;

	public ChatModerationQueueService(JdbcTemplate jdbc, ChatRoomService rooms) {
		this.jdbc = jdbc;
		this.rooms = rooms;
	}

	/**
	 * Messages with open reports: urgent ones first, then hidden ones, then the oldest report. Deleted messages stay in
	 * the list, as what they said may matter; ordinary reports on a message that is removed already do not.
	 */
	@Transactional(readOnly = true)
	public Items<ReportedMessage> reports(UUID brandId) {
		String urgent = "r.reason IN " + ChatModerationService.URGENT;
		String mine;
		Object[] parameters;
		if (brandId == null) {
			mine = "(m.state <> 'REMOVED' OR r.reason IN " + ChatModerationService.FOR_PLATFORM + ")";
			parameters = new Object[0];
		}
		else {
			rooms.requireRoom(brandId);
			// one that is hidden for an urgent report is the platform's, and the brand is not told why it is gone
			mine = "m.brand_id = ? AND m.state <> 'REMOVED' AND r.reason NOT IN " + ChatModerationService.FOR_PLATFORM
					+ " AND NOT (m.state = 'HELD' AND EXISTS (SELECT 1 FROM chat_report u WHERE u.message_id = m.message_id "
					+ "AND u.action_id IS NULL AND u.reason IN " + ChatModerationService.URGENT + "))";
			parameters = new Object[] { brandId };
		}
		return items(jdbc.query("SELECT m.*, bool_or(" + urgent + ") AS urgent, string_agg(r.reason, ',') AS reasons, "
				+ "min(r.created_at) AS first_reported FROM chat_report r JOIN chat_message m USING (message_id) "
				+ "WHERE r.action_id IS NULL AND " + mine + " GROUP BY m.message_id "
				+ "ORDER BY urgent DESC, (m.state = 'HELD') DESC, first_reported, m.message_id LIMIT " + (PAGE + 1),
				(row, index) -> new ReportedMessage(row.getObject("message_id", UUID.class),
						row.getObject("brand_id", UUID.class), row.getObject("author_collector_id", UUID.class),
						row.getString("body"), instant(row.getTimestamp("created_at")), row.getString("state"),
						row.getBoolean("urgent"),
						Arrays.stream(row.getString("reasons").split(","))
								.collect(Collectors.groupingBy(ReportReason::valueOf, Collectors.counting())),
						instant(row.getTimestamp("first_reported"))),
				parameters));
	}

	/** Mutes and bans in force, newest first. A brand sees its own only: those it can lift. */
	@Transactional(readOnly = true)
	public Items<ActiveRestriction> restrictions(UUID brandId, Long before) {
		if (brandId != null) {
			rooms.requireRoom(brandId);
		}
		return items(jdbc.query("SELECT r.*, a.action_no, a.reason, a.note, a.created_at FROM chat_restriction r "
				+ "JOIN chat_moderation_action a USING (action_id) WHERE a.action_no < ? AND " + ChatRoomService.ACTIVE
				+ (brandId == null ? "" : " AND r.brand_id = ? AND NOT r.by_platform")
				+ " ORDER BY a.action_no DESC LIMIT " + (PAGE + 1),
				(row, index) -> new ActiveRestriction(row.getLong("action_no"), row.getObject("restriction_id", UUID.class),
						row.getObject("collector_id", UUID.class), row.getObject("brand_id", UUID.class),
						RestrictionKind.valueOf(row.getString("kind")), row.getBoolean("by_platform"),
						ReportReason.valueOf(row.getString("reason")), row.getString("note"),
						instant(row.getTimestamp("created_at")), instant(row.getTimestamp("until"))),
				brandId == null ? new Object[] { before(before) } : new Object[] { before(before), brandId }));
	}

	/** Everything the platform and the brands did, newest first. */
	@Transactional(readOnly = true)
	public Items<Entry> log(Long before) {
		return entries("", "", before);
	}

	/**
	 * What happened in one brand's room. Of the platform's steps only that they were taken, not why or on what text; and
	 * not that it released a message or closed reports, which would tell of reports the brand must not know about.
	 */
	@Transactional(readOnly = true)
	public Items<Entry> log(UUID brandId, Long before) {
		rooms.requireRoom(brandId);
		// also in the brand's own entries about it: muting the author would otherwise show what was taken away
		String secret = "OR (m.state = 'REMOVED' AND EXISTS (SELECT 1 FROM chat_moderation_action x "
				+ "WHERE x.message_id = m.message_id AND x.by_platform AND x.action = 'REMOVE')) "
				+ "OR (m.state = 'HELD' AND EXISTS (SELECT 1 FROM chat_report u WHERE u.message_id = m.message_id "
				+ "AND u.action_id IS NULL AND u.reason IN " + ChatModerationService.URGENT + ")) ";
		Items<Entry> found = entries(secret, "AND a.brand_id = ? AND NOT (a.by_platform "
				+ "AND a.action IN ('RELEASE', 'CLOSE_REPORTS', 'APPEAL_UPHELD')) ", before, brandId);
		return new Items<>(found.items().stream().map(entry -> entry.byPlatform()
				? new Entry(entry.no(), entry.action(), entry.brandId(), entry.messageId(), null, entry.collectorId(),
						null, true, null, null, entry.createdAt())
				: entry).toList(), found.more());
	}

	private Items<Entry> entries(String withoutText, String which, Long before, Object... parameters) {
		List<Object> all = new ArrayList<>(List.of(before(before)));
		all.addAll(Arrays.asList(parameters));
		return items(jdbc.query("SELECT a.*, CASE WHEN false " + withoutText
				+ "THEN NULL ELSE m.body END AS body FROM chat_moderation_action a "
				+ "LEFT JOIN chat_message m USING (message_id) WHERE a.action_no < ? " + which
				+ "ORDER BY a.action_no DESC LIMIT " + (PAGE + 1),
				(row, index) -> new Entry(row.getLong("action_no"), ModerationAction.valueOf(row.getString("action")),
						row.getObject("brand_id", UUID.class), row.getObject("message_id", UUID.class),
						row.getString("body"), row.getObject("collector_id", UUID.class),
						row.getObject("actor_user_id", UUID.class), row.getBoolean("by_platform"),
						row.getString("reason") == null ? null : ReportReason.valueOf(row.getString("reason")),
						row.getString("note"), instant(row.getTimestamp("created_at"))),
				all.toArray()));
	}

	private static long before(Long before) {
		return before == null ? Long.MAX_VALUE : before;
	}

	static <T> Items<T> items(List<T> found) {
		boolean more = found.size() > PAGE;
		return new Items<>(more ? List.copyOf(found.subList(0, PAGE)) : found, more);
	}

	private static Instant instant(Timestamp value) {
		return value == null ? null : value.toInstant();
	}
}
