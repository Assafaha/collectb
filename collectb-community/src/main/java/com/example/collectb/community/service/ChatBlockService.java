package com.example.collectb.community.service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Not wanting to see somebody (CM-05), in every room. It works one way and the blocked person is not told. Reading leaves
 * their messages out in {@link ChatMessageService}.
 */
@Service
public class ChatBlockService {

	/** @param blockedCollectorId for looking up the name; must not leave the platform */
	public record Block(UUID blockId, UUID blockedCollectorId) {
	}

	private final JdbcTemplate jdbc;
	private final ChatRoomService rooms;

	public ChatBlockService(JdbcTemplate jdbc, ChatRoomService rooms) {
		this.jdbc = jdbc;
		this.rooms = rooms;
	}

	/**
	 * Blocks whoever wrote the message: a message is the only handle on a person. Repeating it changes nothing. Only while
	 * the message is shown, or the list of blocks would tell who wrote one that was taken away.
	 */
	@Transactional
	public void blockAuthor(UUID userId, UUID brandId, UUID messageId) {
		UUID blocker = rooms.requireReader(userId).collectorId();
		rooms.requireRoom(brandId);
		UUID author = jdbc.queryForList("SELECT author_collector_id FROM chat_message WHERE message_id = ? "
				+ "AND brand_id = ? AND author_collector_id <> ? AND state = 'VISIBLE'", UUID.class, messageId, brandId, blocker).stream()
				.findFirst().orElseThrow(ChatMessageNotFoundException::new);
		jdbc.update("INSERT INTO chat_block (blocker_collector_id, blocked_collector_id, created_at) VALUES (?, ?, ?) "
				+ "ON CONFLICT DO NOTHING", blocker, author, Timestamp.from(Instant.now()));
	}

	/** The caller's own blocks, newest first. */
	@Transactional(readOnly = true)
	public List<Block> blocks(UUID userId) {
		return jdbc.query("SELECT block_id, blocked_collector_id FROM chat_block WHERE blocker_collector_id = ? "
				+ "ORDER BY created_at DESC, block_id",
				(row, index) -> new Block(row.getObject("block_id", UUID.class),
						row.getObject("blocked_collector_id", UUID.class)),
				rooms.requireReader(userId).collectorId());
	}

	/** Only the caller's own; one that is not there, or is somebody else's, changes nothing. */
	@Transactional
	public void unblock(UUID userId, UUID blockId) {
		jdbc.update("DELETE FROM chat_block WHERE block_id = ? AND blocker_collector_id = ?", blockId,
				rooms.requireReader(userId).collectorId());
	}
}
