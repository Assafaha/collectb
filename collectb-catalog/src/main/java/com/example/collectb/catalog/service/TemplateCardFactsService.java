package com.example.collectb.catalog.service;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.catalog.entity.Collection;
import com.example.collectb.catalog.entity.CollectibleTemplate;
import com.example.collectb.catalog.model.TemplateStatus;
import com.example.collectb.catalog.repository.CollectionRepository;
import com.example.collectb.catalog.repository.CollectibleTemplateRepository;
import com.example.collectb.catalog.repository.MediaAssetRepository;

/**
 * The template facts a card's metadata file is built from (CAT-09). Internal, with no authorization of its own: the
 * caller is the platform generating a file for a card that exists. A template that was published and is now retired is
 * still answered, because a card bought before the retirement still needs its file; one that was never published is not.
 */
@Service
public class TemplateCardFactsService {

	private final CollectibleTemplateRepository templates;
	private final CollectionRepository collections;
	private final MediaAssetRepository mediaAssets;

	public TemplateCardFactsService(CollectibleTemplateRepository templates, CollectionRepository collections,
			MediaAssetRepository mediaAssets) {
		this.templates = templates;
		this.collections = collections;
		this.mediaAssets = mediaAssets;
	}

	@Transactional(readOnly = true)
	public Optional<TemplateCardFacts> facts(UUID templateId) {
		CollectibleTemplate template = templates.findById(templateId).orElse(null);
		if (template == null || (template.getPublishStatus() != TemplateStatus.PUBLISHED
				&& template.getPublishStatus() != TemplateStatus.RETIRED)) {
			return Optional.empty();
		}
		Collection collection = collections.findById(template.getCollectionId()).orElse(null);
		if (collection == null) {
			return Optional.empty();
		}
		String imageUri = template.getMediaAssetId() == null ? null
				: mediaAssets.findByMediaAssetIdAndBrandId(template.getMediaAssetId(), collection.getBrandId())
						.map(asset -> asset.getCdnUri()).orElse(null);
		return Optional.of(new TemplateCardFacts(template.getTemplateId(), collection.getBrandId(), collection.getName(),
				collection.getDescription(), template.getDisplayName(), template.getRarity(), template.getEditionSize(),
				template.getTraits(), imageUri));
	}
}
