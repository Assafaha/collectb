package com.example.collectb.pack.entity;

import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Membership of a catalog template (by id) in one slot's pool. A template appears at most once per pack. The id
 * is a surrogate on purpose: with a composite key, saving a duplicate would silently move it to another slot.
 */
@Entity
@Table(name = "pack_slot_template")
public class PackSlotTemplate {

	@Id
	@GeneratedValue
	@Column(name = "pack_slot_template_id")
	private UUID packSlotTemplateId;

	@Column(name = "pack_definition_id", nullable = false, updatable = false)
	private UUID packDefinitionId;

	@Column(name = "pack_slot_id", nullable = false, updatable = false)
	private UUID packSlotId;

	@Column(name = "template_id", nullable = false, updatable = false)
	private UUID templateId;

	protected PackSlotTemplate() {
	}

	/** {@code slot} must already be persisted. */
	public static PackSlotTemplate of(PackSlot slot, UUID templateId) {
		PackSlotTemplate member = new PackSlotTemplate();
		member.packDefinitionId = slot.getPackDefinitionId();
		member.packSlotId = Objects.requireNonNull(slot.getPackSlotId(), "slot must be persisted first");
		member.templateId = Objects.requireNonNull(templateId, "templateId");
		return member;
	}

	public UUID getPackSlotTemplateId() {
		return packSlotTemplateId;
	}

	public UUID getPackDefinitionId() {
		return packDefinitionId;
	}

	public UUID getPackSlotId() {
		return packSlotId;
	}

	public UUID getTemplateId() {
		return templateId;
	}
}
