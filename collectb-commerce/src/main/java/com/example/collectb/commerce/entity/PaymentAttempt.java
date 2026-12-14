package com.example.collectb.commerce.entity;

import java.time.Instant;
import java.util.UUID;

import com.example.collectb.commerce.model.AttemptStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

/** The one attempt to collect a transaction's money, written before the provider is called. */
@Entity
@Table(name = "payment_attempt")
public class PaymentAttempt {

	@Id
	@GeneratedValue
	@Column(name = "attempt_id")
	private UUID attemptId;

	@Column(name = "transaction_id", nullable = false, updatable = false)
	private UUID transactionId;

	@Column(nullable = false, updatable = false)
	private String provider;

	@Column(name = "provider_ref")
	private String providerRef;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private AttemptStatus status;

	@Column(name = "amount_minor", nullable = false, updatable = false)
	private long amountMinor;

	@Column(nullable = false, updatable = false)
	private String currency;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected PaymentAttempt() {
		// JPA
	}

	public PaymentAttempt(UUID transactionId, String provider, long amountMinor, String currency) {
		this.transactionId = transactionId;
		this.provider = provider;
		this.status = AttemptStatus.CREATED;
		this.amountMinor = amountMinor;
		this.currency = currency;
	}

	@PrePersist
	protected void onCreate() {
		createdAt = Instant.now();
		updatedAt = createdAt;
	}

	@PreUpdate
	protected void onUpdate() {
		updatedAt = Instant.now();
	}

	/** Records the provider's reference once; a different one later means two payments for one attempt. */
	public void identifiedAs(String reference) {
		if (providerRef == null) {
			providerRef = reference;
		}
		else if (!providerRef.equals(reference)) {
			throw new IllegalStateException("Payment attempt " + attemptId + " already has another provider reference");
		}
	}

	public void moveTo(AttemptStatus next) {
		this.status = next;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}

	public UUID getAttemptId() {
		return attemptId;
	}

	public UUID getTransactionId() {
		return transactionId;
	}

	public String getProvider() {
		return provider;
	}

	public String getProviderRef() {
		return providerRef;
	}

	public AttemptStatus getStatus() {
		return status;
	}

	public long getAmountMinor() {
		return amountMinor;
	}

	public String getCurrency() {
		return currency;
	}
}
