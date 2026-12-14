package com.example.collectb.vault.web;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.Page;

import com.example.collectb.adc.service.SealedPackSummary;

public record SealedPackPageResponse(List<Pack> items, int page, int size, long totalItems, int totalPages) {

	/**
	 * {@code openable} is false while the pack is still being confirmed. {@code transferConfirming} is true while the
	 * chain has not confirmed a transfer of the pack.
	 */
	public record Pack(UUID packId, UUID brandId, String name, int cardCount, boolean openable, Instant acquiredAt,
			boolean transferConfirming) {
	}

	static SealedPackPageResponse from(Page<SealedPackSummary> packs, Map<UUID, String> names) {
		return new SealedPackPageResponse(packs.stream()
				.map(pack -> new Pack(pack.packId(), pack.brandId(), names.get(pack.packDefinitionId()),
						pack.cardCount(), pack.openable(), pack.acquiredAt(), pack.transferConfirming()))
				.toList(), packs.getNumber(), packs.getSize(), packs.getTotalElements(),
				packs.getTotalPages());
	}
}
