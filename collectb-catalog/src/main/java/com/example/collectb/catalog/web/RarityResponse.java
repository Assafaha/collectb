package com.example.collectb.catalog.web;

import java.util.UUID;

import com.example.collectb.catalog.entity.Rarity;

public record RarityResponse(UUID rarityId, String name, int sortOrder) {

	public static RarityResponse from(Rarity rarity) {
		return new RarityResponse(rarity.getRarityId(), rarity.getName(), rarity.getSortOrder());
	}
}
