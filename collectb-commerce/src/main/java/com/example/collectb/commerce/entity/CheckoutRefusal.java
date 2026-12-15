package com.example.collectb.commerce.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Append-only record of a buyer refused for age or place: who, why, and the country and state they were in. */
@Entity
@Table(name = "checkout_refusal")
public class CheckoutRefusal {

	@Id
	@GeneratedValue
	@Column(name = "refusal_id")
	private UUID refusalId;

	@Column(name = "collector_id", nullable = false, updatable = false)
	private UUID collectorId;

	@Column(nullable = false, updatable = false)
	private String reason;

	@Column(updatable = false)
	private String country;

	@Column(updatable = false)
	private String region;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	protected CheckoutRefusal() {
	}

	public CheckoutRefusal(UUID collectorId, String reason, String country, String region) {
		this.collectorId = collectorId;
		this.reason = reason;
		this.country = country;
		this.region = region;
		this.createdAt = Instant.now();
	}

	public UUID getCollectorId() {
		return collectorId;
	}

	public String getReason() {
		return reason;
	}
}
