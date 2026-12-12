package com.example.collectb.pack.service;

import java.util.List;
import java.util.UUID;

import com.example.collectb.pack.entity.PackDefinition;
import com.example.collectb.pack.entity.PackSlot;

/** A definition with its slots and their pools. */
public record PackView(PackDefinition definition, List<SlotView> slots) {

	public record SlotView(PackSlot slot, List<UUID> templateIds) {
	}

	/** Cards in one pack. */
	public int packSize() {
		return slots.stream().mapToInt(view -> view.slot().getItemCount()).sum();
	}
}
