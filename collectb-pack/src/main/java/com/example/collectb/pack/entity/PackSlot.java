package com.example.collectb.pack.entity;

import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One slot of a pack: how many cards it draws, and where it sits. Its odds are {@link PackSlotRarity} rows. */
@Entity
@Table(name = "pack_slot")
public class PackSlot {

	@Id
	@GeneratedValue
	@Column(name = "pack_slot_id")
	private UUID packSlotId;

	@Column(name = "pack_definition_id", nullable = false, updatable = false)
	private UUID packDefinitionId;

	@Column(name = "item_count", nullable = false, updatable = false)
	private int itemCount;

	@Column(name = "slot_order", nullable = false, updatable = false)
	private int slotOrder;

	protected PackSlot() {
	}

	public static PackSlot of(UUID packDefinitionId, int itemCount, int slotOrder) {
		Objects.requireNonNull(packDefinitionId, "packDefinitionId");
		if (itemCount <= 0 || slotOrder <= 0) {
			throw new IllegalArgumentException("item count and slot order must be positive");
		}
		PackSlot slot = new PackSlot();
		slot.packDefinitionId = packDefinitionId;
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

	public int getItemCount() {
		return itemCount;
	}

	public int getSlotOrder() {
		return slotOrder;
	}
}
