package com.example.collectb.community.service;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.example.collectb.community.service.ChatAccessDeniedException.Reason;
import com.example.collectb.community.service.ChatBrandPolicy.BrandRoom;
import com.example.collectb.community.service.ChatParticipantPolicy.Age;
import com.example.collectb.community.service.ChatParticipantPolicy.Participant;

/** One room per brand (CM-02): which there are, and who may enter. */
@Service
public class ChatRoomService {

	/** A chat_restriction that is neither lifted nor over. */
	static final String ACTIVE = "lifted_at IS NULL AND (until IS NULL OR until > now())";

	private final ChatBrandPolicy brands;
	private final ChatParticipantPolicy participants;
	private final JdbcTemplate jdbc;

	public ChatRoomService(ChatBrandPolicy brands, ChatParticipantPolicy participants, JdbcTemplate jdbc) {
		this.brands = brands;
		this.participants = participants;
		this.jdbc = jdbc;
	}

	public List<BrandRoom> rooms(UUID userId) {
		requireNotBanned(requireReader(userId), null);
		return brands.rooms();
	}

	public BrandRoom room(UUID userId, UUID brandId) {
		requireVisitor(userId, brandId);
		return requireRoom(brandId);
	}

	/** Somebody who may be in this room: a reader who is not banned from it. */
	Participant requireVisitor(UUID userId, UUID brandId) {
		Participant participant = requireReader(userId);
		requireRoom(brandId);
		requireNotBanned(participant, brandId);
		return participant;
	}

	/** @param brandId null asks about bans from all rooms only */
	void requireNotBanned(Participant participant, UUID brandId) {
		if (restricted(participant, brandId, RestrictionKind.BAN)) {
			throw new ChatAccessDeniedException(Reason.BANNED);
		}
	}

	boolean restricted(Participant participant, UUID brandId, RestrictionKind kind) {
		return jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM chat_restriction WHERE collector_id = ? AND kind = ? "
				+ "AND (brand_id IS NULL OR brand_id = ?) AND " + ACTIVE + ")", Boolean.class,
				participant.collectorId(), kind.name(), brandId);
	}

	/** Reading needs an active collector who has not said they are too young; a missing birth date only stops posting. */
	Participant requireReader(UUID userId) {
		Participant participant = participants.participant(userId)
				.orElseThrow(() -> new ChatAccessDeniedException(Reason.NOT_A_COLLECTOR));
		if (!participant.active()) {
			throw new ChatAccessDeniedException(Reason.ACCOUNT_NOT_ACTIVE);
		}
		if (participant.age() == Age.TOO_YOUNG) {
			throw new ChatAccessDeniedException(Reason.TOO_YOUNG);
		}
		return participant;
	}

	BrandRoom requireRoom(UUID brandId) {
		return brands.room(brandId).orElseThrow(ChatRoomNotFoundException::new);
	}
}
