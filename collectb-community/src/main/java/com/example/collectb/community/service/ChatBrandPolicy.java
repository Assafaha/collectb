package com.example.collectb.community.service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Port to the Brand context: which brands have a room. Implemented in collectb-platform-api. */
public interface ChatBrandPolicy {

	/** @param open whether anything new may be written; a room that is not open can still be read */
	record BrandRoom(UUID brandId, String brandName, boolean open) {
	}

	/** Every brand that has a room, by name. */
	List<BrandRoom> rooms();

	Optional<BrandRoom> room(UUID brandId);
}
