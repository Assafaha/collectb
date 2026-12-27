package com.example.collectb.collector.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.example.collectb.collector.model.CollectorAccountStatus;
import com.example.collectb.collector.model.CollectorEligibilityStatus;
import com.example.collectb.collector.model.CollectorKycStatus;
import com.example.collectb.collector.model.CollectorOnboardingStatus;
import com.example.collectb.collector.model.CollectorSuspensionSource;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

/**
 * The collector profile. {@code preferences} (JSONB) is intentionally not mapped in this slice.
 */
@Entity
@Table(name = "collector")
public class Collector {

	@Id
	@GeneratedValue
	@Column(name = "collector_id")
	private UUID collectorId;

	@Column(name = "user_id", nullable = false, updatable = false)
	private UUID userId;

	@Column(name = "display_name", nullable = false)
	private String displayName;

	@Enumerated(EnumType.STRING)
	@Column(name = "account_status", nullable = false)
	private CollectorAccountStatus accountStatus;

	/** Who suspended the collector; set only while SUSPENDED. Null on a legacy row is treated as IDENTITY. */
	@Enumerated(EnumType.STRING)
	@Column(name = "suspension_source")
	private CollectorSuspensionSource suspensionSource;

	@Enumerated(EnumType.STRING)
	@Column(name = "kyc_status", nullable = false)
	private CollectorKycStatus kycStatus;

	@Enumerated(EnumType.STRING)
	@Column(name = "eligibility_status", nullable = false)
	private CollectorEligibilityStatus eligibilityStatus;

	@Enumerated(EnumType.STRING)
	@Column(name = "onboarding_status", nullable = false)
	private CollectorOnboardingStatus onboardingStatus;

	/** Confirmed once by the collector; the basis of every age check. */
	@Column(name = "birth_date")
	private LocalDate birthDate;

	/** When the birth date was confirmed. */
	@Column(name = "age_confirmed_at")
	private Instant ageConfirmedAt;

	/** ISO 3166-1 alpha-2, as the collector declared it. */
	@Column(name = "country")
	private String country;

	/** For the US: the state, DC or territory code. */
	@Column(name = "region")
	private String region;

	/** The public name in the community, unique whatever the capitals; null until chosen. */
	@Column(name = "nickname")
	private String nickname;

	@Column(name = "nickname_changed_at")
	private Instant nicknameChangedAt;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected Collector() {
	}

	public Collector(UUID userId, String displayName) {
		this.userId = userId;
		this.displayName = displayName;
		this.accountStatus = CollectorAccountStatus.ACTIVE;
		this.kycStatus = CollectorKycStatus.NOT_STARTED;
		this.eligibilityStatus = CollectorEligibilityStatus.ELIGIBLE;
		this.onboardingStatus = CollectorOnboardingStatus.NOT_STARTED;
	}

	@PrePersist
	protected void onCreate() {
		Instant now = Instant.now();
		createdAt = now;
		updatedAt = now;
	}

	@PreUpdate
	protected void onUpdate() {
		updatedAt = Instant.now();
	}

	public UUID getCollectorId() {
		return collectorId;
	}

	public UUID getUserId() {
		return userId;
	}

	public String getDisplayName() {
		return displayName;
	}

	public CollectorAccountStatus getAccountStatus() {
		return accountStatus;
	}

	/** Moves to {@code accountStatus}; {@code source} is recorded only when the new status is SUSPENDED. */
	public void changeAccountStatus(CollectorAccountStatus accountStatus, CollectorSuspensionSource source) {
		this.accountStatus = accountStatus;
		this.suspensionSource = accountStatus == CollectorAccountStatus.SUSPENDED ? source : null;
	}

	public CollectorSuspensionSource getSuspensionSource() {
		return suspensionSource;
	}

	public CollectorKycStatus getKycStatus() {
		return kycStatus;
	}

	public CollectorEligibilityStatus getEligibilityStatus() {
		return eligibilityStatus;
	}

	public CollectorOnboardingStatus getOnboardingStatus() {
		return onboardingStatus;
	}

	public LocalDate getBirthDate() {
		return birthDate;
	}

	public Instant getAgeConfirmedAt() {
		return ageConfirmedAt;
	}

	public String getCountry() {
		return country;
	}

	public String getRegion() {
		return region;
	}

	/** The birth date is set once; the place can change. */
	public void declareDetails(LocalDate birthDate, String country, String region, Instant now) {
		if (this.birthDate == null) {
			this.birthDate = birthDate;
			this.ageConfirmedAt = now;
		}
		this.country = country;
		this.region = region;
	}

	public String getNickname() {
		return nickname;
	}

	public Instant getNicknameChangedAt() {
		return nicknameChangedAt;
	}

	public void changeNickname(String nickname, Instant now) {
		this.nickname = nickname;
		this.nicknameChangedAt = now;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}
}
