package com.example.collectb.pack.service;

import java.util.List;
import java.util.UUID;

import com.example.collectb.pack.entity.PackDefinition;
import com.example.collectb.pack.entity.PackSlot;

/** A definition with its slots and their odds. */
public record PackView(PackDefinition definition, List<SlotView> slots) {

	public record SlotView(PackSlot slot, List<OptionView> options) {
	}

	/** {@code templateCount}: frozen templates still published once the pack is, otherwise what is published in the set now. */
	public record OptionView(UUID rarityId, String rarityName, int weightBp, int templateCount) {
	}
}
