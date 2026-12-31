package com.example.collectb.community.web;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.example.collectb.collector.service.NicknameService;

/** The nicknames for a list, in one read. Nobody without one, and nobody whose account is closed, is in it. */
@Component
class ChatNicknames {

	private final NicknameService nicknames;

	ChatNicknames(NicknameService nicknames) {
		this.nicknames = nicknames;
	}

	Map<UUID, String> of(Collection<UUID> collectorIds) {
		Map<UUID, String> names = new HashMap<>();
		nicknames.publicNames(collectorIds.stream().filter(Objects::nonNull).collect(Collectors.toSet()))
				.forEach((id, name) -> {
					if (!name.closed() && name.nickname() != null) {
						names.put(id, name.nickname());
					}
				});
		return names;
	}
}
