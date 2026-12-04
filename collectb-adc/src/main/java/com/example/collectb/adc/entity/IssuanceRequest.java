package com.example.collectb.adc.entity;

import java.time.Instant;
import java.util.UUID;

import com.example.collectb.adc.model.IssuanceRequestStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

/** A recorded, idempotent request to issue an ADC. Created by {@code IssuanceRequestService}; never edited except to record its outcome. */
@Entity
@Table(name = "issuance_request")
public class IssuanceRequest {

	@Id
	@Column(name = "request_id")
	private UUID requestId;

	@Column(name = "brand_id", nullable = false, updatable = false)
	private UUID brandId;

	@Column(name = "requested_by_user_id", nullable = false, updatable = false)
	private UUID requestedByUserId;

	@Column(name = "idempotency_key", nullable = false, updatable = false)
	private String idempotencyKey;

	@Column(name = "template_id", nullable = false, updatable = false)
	private UUID templateId;

	@Column(name = "collector_id", nullable = false, updatable = false)
	private UUID collectorId;

	@Column(name = "fingerprint", nullable = false, updatable = false)
	private String fingerprint;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private IssuanceRequestStatus status;

	@Column(name = "adc_id")
	private UUID adcId;

	@Column(name = "failure_reason")
	private String failureReason;

	@Column(name = "created_at", nullable = false, insertable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected IssuanceRequest() {
	}

	@PreUpdate
	protected void onUpdate() {
		updatedAt = Instant.now();
	}

	/** The request led to this ADC. Only a request that is still RECEIVED can be accepted. */
	public void accept(UUID adc) {
		requireReceived();
		this.adcId = java.util.Objects.requireNonNull(adc, "adc");
		this.status = IssuanceRequestStatus.ACCEPTED;
	}

	/** The request was refused before any ADC was created (for example the template was not issuable). */
	public void reject(String reason) {
		requireReceived();
		if (reason == null || reason.isBlank()) {
			throw new IllegalArgumentException("a rejection reason is required");
		}
		this.failureReason = reason.trim().length() > 1000 ? reason.trim().substring(0, 1000) : reason.trim();
		this.status = IssuanceRequestStatus.REJECTED;
	}

	private void requireReceived() {
		if (status != IssuanceRequestStatus.RECEIVED) {
			throw new IllegalStateException("Issuance request " + requestId + " is already " + status);
		}
	}

	public UUID getRequestId() {
		return requestId;
	}

	public UUID getBrandId() {
		return brandId;
	}

	public UUID getRequestedByUserId() {
		return requestedByUserId;
	}

	public String getIdempotencyKey() {
		return idempotencyKey;
	}

	public UUID getTemplateId() {
		return templateId;
	}

	public UUID getCollectorId() {
		return collectorId;
	}

	public String getFingerprint() {
		return fingerprint;
	}

	public IssuanceRequestStatus getStatus() {
		return status;
	}

	public UUID getAdcId() {
		return adcId;
	}

	public String getFailureReason() {
		return failureReason;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}
}
