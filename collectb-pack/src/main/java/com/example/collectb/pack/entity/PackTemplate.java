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

/** A template (by id) that a published pack can draw, under its rarity at publish. */
@Entity
@Table(name = "pack_template")
public class PackTemplate implements Persistable<PackTemplate.Key> {

	@Embeddable
	public record Key(@Column(name = "pack_definition_id") UUID packDefinitionId,
			@Column(name = "template_id") UUID templateId) implements Serializable {
	}

	@EmbeddedId
	private Key id;

	@Column(name = "rarity_id", nullable = false, updatable = false)
	private UUID rarityId;

	protected PackTemplate() {
	}

	public static PackTemplate of(UUID packDefinitionId, UUID templateId, UUID rarityId) {
		PackTemplate member = new PackTemplate();
		member.id = new Key(Objects.requireNonNull(packDefinitionId, "packDefinitionId"),
				Objects.requireNonNull(templateId, "templateId"));
		member.rarityId = Objects.requireNonNull(rarityId, "rarityId");
		return member;
	}

	@Override
	public Key getId() {
		return id;
	}

	/** Frozen, so saving is always an insert. */
	@Override
	public boolean isNew() {
		return true;
	}

	public UUID getTemplateId() {
		return id.templateId();
	}

	public UUID getRarityId() {
		return rarityId;
	}
}
