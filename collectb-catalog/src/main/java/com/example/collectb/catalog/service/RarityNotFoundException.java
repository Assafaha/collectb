package com.example.collectb.catalog.service;

import java.util.UUID;

public class RarityNotFoundException extends RuntimeException {

	public RarityNotFoundException(UUID rarityId) {
		super("Rarity not found: " + rarityId);
	}
}
