package com.example.collectb.pack.entity;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.springframework.data.domain.Persistable;

/** The chance, in basis points, that a card of a slot has this rarity. Written once, replaced with its slot. */
@Entity
@Table(name = "pack_slot_rarity")
public class PackSlotRarity implements Persistable<PackSlotRarity.Key> {

	@Embeddable
	public record Key(@Column(name = "pack_slot_id") UUID packSlotId, @Column(name = "rarity_id") UUID rarityId)
			implements Serializable {
	}

	@EmbeddedId
	private Key id;

	@Column(name = "weight_bp", nullable = false, updatable = false)
	private int weightBp;

	protected PackSlotRarity() {
	}

	/** {@code slot} must already be persisted. */
	public static PackSlotRarity of(PackSlot slot, UUID rarityId, int weightBp) {
		PackSlotRarity option = new PackSlotRarity();
		option.id = new Key(Objects.requireNonNull(slot.getPackSlotId(), "slot must be persisted first"),
				Objects.requireNonNull(rarityId, "rarityId"));
		option.weightBp = weightBp;
		return option;
	}

	@Override
	public Key getId() {
		return id;
	}

	/** Never updated, so saving is always an insert. */
	@Override
	public boolean isNew() {
		return true;
	}

	public UUID getPackSlotId() {
		return id.packSlotId();
	}

	public UUID getRarityId() {
		return id.rarityId();
	}

	public int getWeightBp() {
		return weightBp;
	}
}
