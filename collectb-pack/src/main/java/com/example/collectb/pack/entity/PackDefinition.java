package com.example.collectb.pack.entity;

import java.time.Instant;
import java.util.Currency;
import java.util.Objects;
import java.util.UUID;

import com.example.collectb.pack.model.PackDefinitionStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * A brand's definition of a pack that can be sold: the set it draws from, price, sale window and review state. Its
 * slots, their odds and the frozen templates are separate rows referring to it by id. References to other contexts are plain ids.
 */
@Entity
@Table(name = "pack_definition")
public class PackDefinition {

	/** Matches the width of {@code pack_definition.name}. */
	public static final int MAX_NAME_LENGTH = 200;

	@Id
	@GeneratedValue
	@Column(name = "pack_definition_id")
	private UUID packDefinitionId;

	@Column(name = "brand_id", nullable = false, updatable = false)
	private UUID brandId;

	@Column(name = "name", nullable = false)
	private String name;

	/** The set every card of the pack is drawn from. */
	@Column(name = "collection_id", nullable = false)
	private UUID collectionId;

	/** Cards in one pack. */
	@Column(name = "card_count", nullable = false)
	private int cardCount;

	/** In the currency's minor unit (cents for USD). Never a floating-point amount. */
	@Column(name = "price_minor", nullable = false)
	private long priceMinor;

	@Column(name = "currency", nullable = false)
	private String currency;

	/** How many of this pack one collector may buy; null leaves the platform default. */
	@Column(name = "max_per_collector")
	private Integer maxPerCollector;

	@Column(name = "sale_starts_at")
	private Instant saleStartsAt;

	@Column(name = "sale_ends_at")
	private Instant saleEndsAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private PackDefinitionStatus status;

	@Column(name = "created_by_user_id", nullable = false, updatable = false)
	private UUID createdByUserId;

	@Column(name = "updated_by_user_id", nullable = false)
	private UUID updatedByUserId;

	@Column(name = "approved_by_user_id")
	private UUID approvedByUserId;

	@Column(name = "approved_at")
	private Instant approvedAt;

	@Column(name = "published_by_user_id")
	private UUID publishedByUserId;

	@Column(name = "published_at")
	private Instant publishedAt;

	@Column(name = "retired_by_user_id")
	private UUID retiredByUserId;

	@Column(name = "retired_at")
	private Instant retiredAt;

	@Column(name = "review_comment")
	private String reviewComment;

	@Version
	@Column(name = "version", nullable = false)
	private long version;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	protected PackDefinition() {
	}

	/** A new draft. A null sale bound means that side of the window is open. */
	public static PackDefinition draft(UUID brandId, String name, long priceMinor, String currency,
			Instant saleStartsAt, Instant saleEndsAt, UUID collectionId, int cardCount, UUID actorUserId) {
		Objects.requireNonNull(brandId, "brandId");
		Objects.requireNonNull(actorUserId, "actorUserId");
		PackDefinition pack = new PackDefinition();
		pack.brandId = brandId;
		pack.apply(name, priceMinor, currency, saleStartsAt, saleEndsAt);
		pack.drawsFrom(collectionId, cardCount);
		pack.status = PackDefinitionStatus.DRAFT;
		pack.createdByUserId = actorUserId;
		pack.updatedByUserId = actorUserId;
		return pack;
	}

	private void drawsFrom(UUID collection, int cards) {
		if (collection == null || cards < 1) {
			throw new IllegalArgumentException("a pack needs a collection set and at least one card");
		}
		collectionId = collection;
		cardCount = cards;
	}

	private void apply(String name, long priceMinor, String currency, Instant saleStartsAt, Instant saleEndsAt) {
		if (name == null || name.isBlank() || name.strip().length() > MAX_NAME_LENGTH) {
			throw new IllegalArgumentException("name is required and at most " + MAX_NAME_LENGTH + " characters");
		}
		if (priceMinor <= 0) {
			throw new IllegalArgumentException("price must be positive");
		}
		if (saleStartsAt != null && saleEndsAt != null && !saleEndsAt.isAfter(saleStartsAt)) {
			throw new IllegalArgumentException("sale end must be after sale start");
		}
		if (currency == null) {
			throw new IllegalArgumentException("currency is required");
		}
		this.name = name.strip();
		this.priceMinor = priceMinor;
		// Throws IllegalArgumentException for anything that is not an ISO 4217 code.
		this.currency = Currency.getInstance(currency).getCurrencyCode();
		this.saleStartsAt = saleStartsAt;
		this.saleEndsAt = saleEndsAt;
	}

	/**
	 * Replaces the content of an editable definition. Always moves {@code updatedAt}, so the optimistic-lock
	 * version also advances when only the slots changed.
	 */
	public void revise(String name, long priceMinor, String currency, Instant saleStartsAt, Instant saleEndsAt,
			UUID collectionId, int cardCount, UUID actorUserId) {
		requireStatus(PackDefinitionStatus.DRAFT, PackDefinitionStatus.CHANGES_REQUESTED);
		apply(name, priceMinor, currency, saleStartsAt, saleEndsAt);
		drawsFrom(collectionId, cardCount);
		updatedByUserId = Objects.requireNonNull(actorUserId, "actorUserId");
		updatedAt = Instant.now();
	}

	/** Part of the reviewed content, so only while the pack can be edited. */
	public void limitPerCollector(Integer max) {
		requireStatus(PackDefinitionStatus.DRAFT, PackDefinitionStatus.CHANGES_REQUESTED);
		if (max != null && (max < 1 || max > 10_000)) {
			throw new IllegalArgumentException("maxPerCollector must be between 1 and 10000");
		}
		maxPerCollector = max;
	}

	public Integer getMaxPerCollector() {
		return maxPerCollector;
	}

	public void submitForReview() {
		requireStatus(PackDefinitionStatus.DRAFT, PackDefinitionStatus.CHANGES_REQUESTED);
		status = PackDefinitionStatus.READY_FOR_REVIEW;
		reviewComment = null;
	}

	/** Back to draft from review, or from an approval that was never published; a new review is then needed. */
	public void withdraw() {
		requireStatus(PackDefinitionStatus.READY_FOR_REVIEW, PackDefinitionStatus.APPROVED);
		status = PackDefinitionStatus.DRAFT;
		approvedByUserId = null;
		approvedAt = null;
		reviewComment = null;
	}

	public void approve(UUID reviewerUserId, String comment) {
		requireStatus(PackDefinitionStatus.READY_FOR_REVIEW);
		status = PackDefinitionStatus.APPROVED;
		approvedByUserId = Objects.requireNonNull(reviewerUserId, "reviewerUserId");
		approvedAt = Instant.now();
		reviewComment = comment;
	}

	public void requestChanges(String comment) {
		requireStatus(PackDefinitionStatus.READY_FOR_REVIEW);
		status = PackDefinitionStatus.CHANGES_REQUESTED;
		reviewComment = Objects.requireNonNull(comment, "comment");
	}

	public void publish(UUID actorUserId) {
		requireStatus(PackDefinitionStatus.APPROVED);
		status = PackDefinitionStatus.PUBLISHED;
		publishedByUserId = Objects.requireNonNull(actorUserId, "actorUserId");
		publishedAt = Instant.now();
	}

	public void retire(UUID actorUserId) {
		requireStatus(PackDefinitionStatus.PUBLISHED);
		status = PackDefinitionStatus.RETIRED;
		retiredByUserId = Objects.requireNonNull(actorUserId, "actorUserId");
		retiredAt = Instant.now();
	}

	public void requireStatus(PackDefinitionStatus... allowed) {
		for (PackDefinitionStatus candidate : allowed) {
			if (status == candidate) {
				return;
			}
		}
		throw new IllegalStateException("Pack status " + status + " does not allow this operation");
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

	public UUID getPackDefinitionId() {
		return packDefinitionId;
	}

	public UUID getBrandId() {
		return brandId;
	}

	public String getName() {
		return name;
	}

	public UUID getCollectionId() {
		return collectionId;
	}

	public int getCardCount() {
		return cardCount;
	}

	public long getPriceMinor() {
		return priceMinor;
	}

	public String getCurrency() {
		return currency;
	}

	public Instant getSaleStartsAt() {
		return saleStartsAt;
	}

	public Instant getSaleEndsAt() {
		return saleEndsAt;
	}

	public PackDefinitionStatus getStatus() {
		return status;
	}

	public UUID getCreatedByUserId() {
		return createdByUserId;
	}

	public UUID getUpdatedByUserId() {
		return updatedByUserId;
	}

	public UUID getApprovedByUserId() {
		return approvedByUserId;
	}

	public Instant getApprovedAt() {
		return approvedAt;
	}

	public UUID getPublishedByUserId() {
		return publishedByUserId;
	}

	public Instant getPublishedAt() {
		return publishedAt;
	}

	public UUID getRetiredByUserId() {
		return retiredByUserId;
	}

	public Instant getRetiredAt() {
		return retiredAt;
	}

	public String getReviewComment() {
		return reviewComment;
	}

	public long getVersion() {
		return version;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getUpdatedAt() {
		return updatedAt;
	}
}
