package com.example.collectb.adc.entity;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.collectb.adc.model.RegistrationStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/** The official registration record of one ADC (exactly one per ADC). Status changes arrive with the flows that need them. */
@Entity
@Table(name = "registry_entry")
public class RegistryEntry {

	private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-f]{64}");

	@Id
	@GeneratedValue
	@Column(name = "registry_entry_id")
	private UUID registryEntryId;

	@Column(name = "adc_id", nullable = false, updatable = false)
	private UUID adcId;

	@Enumerated(EnumType.STRING)
	@Column(name = "registration_status", nullable = false)
	private RegistrationStatus registrationStatus;

	@Column(name = "authenticity_hash", nullable = false, updatable = false)
	private String authenticityHash;

	@Column(name = "registered_at", nullable = false, updatable = false)
	private Instant registeredAt;

	protected RegistryEntry() {
	}

	private RegistryEntry(UUID adcId, String authenticityHash) {
		this.adcId = Objects.requireNonNull(adcId, "adcId");
		if (authenticityHash == null || !SHA256_HEX.matcher(authenticityHash).matches()) {
			throw new IllegalArgumentException("authenticityHash must be 64 lowercase hex characters (SHA-256)");
		}
		this.authenticityHash = authenticityHash;
		this.registrationStatus = RegistrationStatus.REGISTERED;
	}

	public static RegistryEntry register(UUID adcId, String authenticityHash) {
		return new RegistryEntry(adcId, authenticityHash);
	}

	@PrePersist
	protected void onCreate() {
		registeredAt = Instant.now();
	}

	public UUID getRegistryEntryId() {
		return registryEntryId;
	}

	public UUID getAdcId() {
		return adcId;
	}

	public RegistrationStatus getRegistrationStatus() {
		return registrationStatus;
	}

	public String getAuthenticityHash() {
		return authenticityHash;
	}

	public Instant getRegisteredAt() {
		return registeredAt;
	}
}
