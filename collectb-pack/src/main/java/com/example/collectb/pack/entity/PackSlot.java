package com.example.collectb.pack.entity;

import java.util.Objects;
import java.util.UUID;

import com.example.collectb.pack.model.PackSlotType;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One slot of a pack: how many cards it draws from its template pool, and where it sits in the pack. */
@Entity
@Table(name = "pack_slot")
public class PackSlot {

	@Id
	@GeneratedValue
	@Column(name = "pack_slot_id")
	private UUID packSlotId;

	@Column(name = "pack_definition_id", nullable = false, updatable = false)
	private UUID packDefinitionId;

	@Enumerated(EnumType.STRING)
	@Column(name = "slot_type", nullable = false, updatable = false)
	private PackSlotType slotType;

	@Column(name = "rarity", updatable = false)
	private String rarity;

	@Column(name = "item_count", nullable = false, updatable = false)
	private int itemCount;

	@Column(name = "slot_order", nullable = false, updatable = false)
	private int slotOrder;

	protected PackSlot() {
	}

	/** A slot drawing {@code itemCount} cards; {@code rarity} is an optional label (the pool is authoritative). */
	public static PackSlot fixedCount(UUID packDefinitionId, String rarity, int itemCount, int slotOrder) {
		Objects.requireNonNull(packDefinitionId, "packDefinitionId");
		if (itemCount <= 0 || slotOrder <= 0) {
			throw new IllegalArgumentException("item count and slot order must be positive");
		}
		PackSlot slot = new PackSlot();
		slot.packDefinitionId = packDefinitionId;
		slot.slotType = PackSlotType.FIXED_COUNT;
		slot.rarity = rarity == null || rarity.isBlank() ? null : rarity.strip();
		slot.itemCount = itemCount;
		slot.slotOrder = slotOrder;
		return slot;
	}

	public UUID getPackSlotId() {
		return packSlotId;
	}

	public UUID getPackDefinitionId() {
		return packDefinitionId;
	}

	public PackSlotType getSlotType() {
		return slotType;
	}

	public String getRarity() {
		return rarity;
	}

	public int getItemCount() {
		return itemCount;
	}

	public int getSlotOrder() {
		return slotOrder;
	}
}
