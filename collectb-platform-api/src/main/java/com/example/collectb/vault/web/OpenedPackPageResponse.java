package com.example.collectb.vault.web;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.Page;

import com.example.collectb.adc.service.OpenedPackSummary;

public record OpenedPackPageResponse(List<Pack> items, int page, int size, long totalItems, int totalPages) {

	public record Pack(UUID packId, UUID brandId, String name, int cardCount, Instant openedAt) {
	}

	static OpenedPackPageResponse from(Page<OpenedPackSummary> packs, Map<UUID, String> names) {
		return new OpenedPackPageResponse(packs.stream()
				.map(pack -> new Pack(pack.packId(), pack.brandId(), names.get(pack.packDefinitionId()),
						pack.cardCount(), pack.openedAt()))
				.toList(), packs.getNumber(), packs.getSize(), packs.getTotalElements(), packs.getTotalPages());
	}
}
