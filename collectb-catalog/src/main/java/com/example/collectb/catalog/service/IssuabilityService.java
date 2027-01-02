package com.example.collectb.catalog.service;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.catalog.entity.Collection;
import com.example.collectb.catalog.entity.CollectibleTemplate;
import com.example.collectb.catalog.model.CollectionStatus;
import com.example.collectb.catalog.model.TemplateStatus;
import com.example.collectb.catalog.repository.CollectionRepository;
import com.example.collectb.catalog.repository.CollectibleTemplateRepository;

@Service
public class IssuabilityService implements IssuabilityPolicy {

	private final CollectibleTemplateRepository templateRepository;
	private final CollectionRepository collectionRepository;

	public IssuabilityService(CollectibleTemplateRepository templateRepository,
			CollectionRepository collectionRepository) {
		this.templateRepository = templateRepository;
		this.collectionRepository = collectionRepository;
	}

	@Override
	@Transactional(readOnly = true)
	public IssuableTemplate requireIssuable(UUID templateId, UUID brandId, long alreadyIssued) {
		if (alreadyIssued < 0) {
			throw new IllegalArgumentException("alreadyIssued must not be negative");
		}
		CollectibleTemplate template = templateRepository.findById(templateId)
				.orElseThrow(() -> new TemplateNotFoundException("Template not found"));
		Collection collection = collectionRepository.findById(template.getCollectionId())
				.orElseThrow(() -> new TemplateNotFoundException("Template not found"));
		if (!collection.getBrandId().equals(brandId)) {
			throw new TemplateNotFoundException("Template not found");
		}
		if (template.getPublishStatus() != TemplateStatus.PUBLISHED) {
			throw new TemplateNotPublishedException("Template status " + template.getPublishStatus()
					+ " does not allow issuance");
		}
		if (collection.getReleaseStatus() != CollectionStatus.PUBLISHED) {
			throw new TemplateNotPublishedException("Collection status " + collection.getReleaseStatus()
					+ " does not allow issuance");
		}
		long remaining = template.getEditionSize() - alreadyIssued;
		if (remaining <= 0) {
			throw new EditionCapacityExhaustedException("All " + template.getEditionSize()
					+ " editions of the template have been issued");
		}
		return new IssuableTemplate(template.getTemplateId(), collection.getCollectionId(), collection.getBrandId(),
				template.getTemplateCode(), template.getDisplayName(), template.getEditionSize(), remaining);
	}
}
