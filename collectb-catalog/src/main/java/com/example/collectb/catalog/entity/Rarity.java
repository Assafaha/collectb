package com.example.collectb.catalog.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** One level of a brand's rarity list; {@code sortOrder} 1 is the lowest. */
@Entity
@Table(name = "rarity")
public class Rarity {

	@Id
	@GeneratedValue
	@Column(name = "rarity_id")
	private UUID rarityId;

	@Column(name = "brand_id", nullable = false, updatable = false)
	private UUID brandId;

	@Column(nullable = false)
	private String name;

	@Column(name = "sort_order", nullable = false)
	private int sortOrder;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt = Instant.now();

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt = createdAt;

	protected Rarity() {
	}

	public Rarity(UUID brandId, String name, int sortOrder) {
		this.brandId = brandId;
		this.name = name;
		this.sortOrder = sortOrder;
	}

	public void rename(String newName) {
		name = newName;
		updatedAt = Instant.now();
	}

	public void moveTo(int position) {
		if (position != sortOrder) {
			sortOrder = position;
			updatedAt = Instant.now();
		}
	}

	public UUID getRarityId() {
		return rarityId;
	}

	public UUID getBrandId() {
		return brandId;
	}

	public String getName() {
		return name;
	}

	public int getSortOrder() {
		return sortOrder;
	}
}
