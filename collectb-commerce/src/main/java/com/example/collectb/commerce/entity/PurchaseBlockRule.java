package com.example.collectb.commerce.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A place where packs are not sold: a whole country, or one US state. Removing a rule keeps the row, so the history
 * of what was blocked when stays.
 */
@Entity
@Table(name = "purchase_block_rule")
public class PurchaseBlockRule {

	@Id
	@GeneratedValue
	@Column(name = "rule_id")
	private UUID ruleId;

	@Column(nullable = false, updatable = false)
	private String country;

	/** A US state, DC or territory code; null blocks the whole country. */
	@Column(updatable = false)
	private String region;

	@Column(updatable = false)
	private String note;

	@Column(name = "created_by_user_id", nullable = false, updatable = false)
	private UUID createdByUserId;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "removed_by_user_id")
	private UUID removedByUserId;

	@Column(name = "removed_at")
	private Instant removedAt;

	protected PurchaseBlockRule() {
	}

	public PurchaseBlockRule(String country, String region, String note, UUID createdByUserId) {
		this.country = country;
		this.region = region;
		this.note = note;
		this.createdByUserId = createdByUserId;
		this.createdAt = Instant.now();
	}

	public void remove(UUID userId) {
		this.removedByUserId = userId;
		this.removedAt = Instant.now();
	}

	public boolean isActive() {
		return removedAt == null;
	}

	public UUID getRuleId() {
		return ruleId;
	}

	public String getCountry() {
		return country;
	}

	public String getRegion() {
		return region;
	}

	public String getNote() {
		return note;
	}

	public UUID getCreatedByUserId() {
		return createdByUserId;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}
}
