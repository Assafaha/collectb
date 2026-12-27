package com.example.collectb.community.service;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.example.collectb.community.service.ChatAccessDeniedException.Reason;
import com.example.collectb.community.service.ChatBrandPolicy.BrandRoom;
import com.example.collectb.community.service.ChatParticipantPolicy.Age;
import com.example.collectb.community.service.ChatParticipantPolicy.Participant;

/** One room per brand (CM-02): which there are, and who may enter. */
@Service
public class ChatRoomService {

	private final ChatBrandPolicy brands;
	private final ChatParticipantPolicy participants;

	public ChatRoomService(ChatBrandPolicy brands, ChatParticipantPolicy participants) {
		this.brands = brands;
		this.participants = participants;
	}

	public List<BrandRoom> rooms(UUID userId) {
		requireReader(userId);
		return brands.rooms();
	}

	public BrandRoom room(UUID userId, UUID brandId) {
		requireReader(userId);
		return requireRoom(brandId);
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
