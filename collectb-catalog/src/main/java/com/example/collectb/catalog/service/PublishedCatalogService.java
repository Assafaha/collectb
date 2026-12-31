package com.example.collectb.catalog.service;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.JpaSort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.catalog.entity.CollectibleTemplate;
import com.example.collectb.catalog.entity.Collection;
import com.example.collectb.catalog.entity.MediaAsset;
import com.example.collectb.catalog.model.CollectionStatus;
import com.example.collectb.catalog.model.TemplateStatus;
import com.example.collectb.catalog.repository.CollectibleTemplateRepository;
import com.example.collectb.catalog.repository.CollectionRepository;
import com.example.collectb.catalog.repository.MediaAssetRepository;

/**
 * The catalog as the public sees it: published collections whose release has started, and published templates inside
 * them. It has no end-user authorization because it never returns anything else. Whether the brand may be shown at all
 * is the caller's check (Brand owns licensing).
 */
@Service
public class PublishedCatalogService {

	private final CollectionRepository collections;
	private final CollectibleTemplateRepository templates;
	private final MediaAssetRepository mediaAssets;
	private final ObjectProvider<MediaStoragePort> mediaStorage;

	public PublishedCatalogService(CollectionRepository collections, CollectibleTemplateRepository templates,
			MediaAssetRepository mediaAssets, ObjectProvider<MediaStoragePort> mediaStorage) {
		this.collections = collections;
		this.templates = templates;
		this.mediaAssets = mediaAssets;
		this.mediaStorage = mediaStorage;
	}

	/** Newest first; only those whose name contains {@code name}, which may be empty. */
	@Transactional(readOnly = true)
	public Page<PublishedCollection> collections(UUID brandId, String name, int page, int size) {
		return collections
				.findReleased(brandId, CollectionStatus.PUBLISHED, Instant.now(), name,
						PageRequest.of(page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("collectionId"))))
				.map(PublishedCatalogService::toView);
	}

	/** The brands with a released collection whose name contains {@code name}. */
	@Transactional(readOnly = true)
	public List<UUID> brandsWithCollectionNamed(String name) {
		return collections.findBrandIdsWithReleased(CollectionStatus.PUBLISHED, Instant.now(), name);
	}

	@Transactional(readOnly = true)
	public Optional<PublishedCollection> collection(UUID collectionId) {
		return collections.findById(collectionId).filter(PublishedCatalogService::released)
				.map(PublishedCatalogService::toView);
	}

	/**
	 * The published templates of a collection obtained from {@link #collection}. An empty name or rarity does not
	 * narrow the list.
	 */
	@Transactional(readOnly = true)
	public Page<PublishedTemplate> templates(PublishedCollection collection, String name, String rarity,
			PublishedTemplateSort sort, int page, int size) {
		Page<CollectibleTemplate> found = templates.search(collection.collectionId(), TemplateStatus.PUBLISHED, name,
				rarity, PageRequest.of(page, size, order(sort)));
		Map<UUID, String> contentTypes = mediaAssets
				.findAllById(found.stream().map(CollectibleTemplate::getMediaAssetId).filter(Objects::nonNull).toList())
				.stream()
				.filter(asset -> asset.getContentType() != null)
				.collect(Collectors.toMap(MediaAsset::getMediaAssetId, MediaAsset::getContentType));
		return found.map(template -> toView(template, collection.brandId(),
				template.getMediaAssetId() == null ? null : contentTypes.get(template.getMediaAssetId())));
	}

	/** The rarities a visitor can filter a collection obtained from {@link #collection} by, highest first. */
	@Transactional(readOnly = true)
	public List<String> rarities(PublishedCollection collection) {
		return templates.findRarityNames(collection.collectionId(), TemplateStatus.PUBLISHED);
	}

	/** Every order ends on the set order, so pages never overlap. */
	private static Sort order(PublishedTemplateSort sort) {
		JpaSort first = switch (sort) {
			case SET -> null;
			case NAME -> JpaSort.unsafe("lower(t.displayName)");
			case RARITY -> JpaSort.unsafe(Sort.Direction.DESC, "coalesce(r.sortOrder, 0)");
			case EDITION -> JpaSort.unsafe("t.editionSize");
		};
		Sort set = Sort.by("templateCode", "templateId");
		return first == null ? set : first.and(set);
	}

	/** Empty unless the template is published and its collection released: one without the other stays hidden. */
	@Transactional(readOnly = true)
	public Optional<PublishedTemplate> template(UUID templateId) {
		return templates.findById(templateId)
				.filter(template -> template.getPublishStatus() == TemplateStatus.PUBLISHED)
				.flatMap(template -> collection(template.getCollectionId())
						.map(collection -> toView(template, collection.brandId(), contentType(template))));
	}

	/** A URL for the artwork of a template obtained from {@link #template}; empty when it has none in storage. */
	@Transactional(readOnly = true)
	public Optional<MediaDownloadUrl> artwork(PublishedTemplate template) {
		if (template.mediaAssetId() == null) {
			return Optional.empty();
		}
		return mediaAssets.findByMediaAssetIdAndBrandId(template.mediaAssetId(), template.brandId()).flatMap(asset -> {
			MediaStoragePort storage = mediaStorage.getIfAvailable();
			if (storage == null) {
				throw new MediaStorageNotConfiguredException();
			}
			return storage.resolveKey(template.brandId(), URI.create(asset.getStorageUri()))
					.map(key -> storage.createDownload(template.brandId(), key));
		});
	}

	private String contentType(CollectibleTemplate template) {
		return template.getMediaAssetId() == null ? null
				: mediaAssets.findById(template.getMediaAssetId()).map(MediaAsset::getContentType).orElse(null);
	}

	private static boolean released(Collection collection) {
		return collection.getReleaseStatus() == CollectionStatus.PUBLISHED
				&& (collection.getReleaseStartAt() == null || !collection.getReleaseStartAt().isAfter(Instant.now()));
	}

	private static PublishedCollection toView(Collection collection) {
		return new PublishedCollection(collection.getCollectionId(), collection.getBrandId(),
				collection.getCollectionCode(), collection.getName(), collection.getDescription(),
				collection.getReleaseStartAt(), collection.getReleaseEndAt());
	}

	private static PublishedTemplate toView(CollectibleTemplate template, UUID brandId, String contentType) {
		return new PublishedTemplate(template.getTemplateId(), template.getCollectionId(), brandId,
				template.getTemplateCode(), template.getDisplayName(), template.getRarity(), template.getEditionSize(),
				template.getTraits() == null ? Map.of() : template.getTraits(), template.getMediaAssetId(), contentType);
	}
}
