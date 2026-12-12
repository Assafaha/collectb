package com.example.collectb.catalog.service;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.catalog.model.CollectionStatus;
import com.example.collectb.catalog.model.TemplateStatus;
import com.example.collectb.catalog.repository.CollectionRepository;
import com.example.collectb.catalog.repository.CollectibleTemplateRepository;

/**
 * Bulk, non-throwing answer to "whose is this template and may it be issued". Internal, with no authorization of
 * its own: the caller must not reveal anything about another brand's template. Stock is not considered.
 */
@Service
public class TemplateAvailabilityService {

	/** {@code issuable} means the template and its collection are both published. */
	public record TemplateAvailability(UUID templateId, UUID brandId, boolean issuable) {
	}

	private final CollectibleTemplateRepository templateRepository;
	private final CollectionRepository collectionRepository;

	public TemplateAvailabilityService(CollectibleTemplateRepository templateRepository,
			CollectionRepository collectionRepository) {
		this.templateRepository = templateRepository;
		this.collectionRepository = collectionRepository;
	}

	/** By template id; unknown ids are simply absent. */
	@Transactional(readOnly = true)
	public Map<UUID, TemplateAvailability> findByIds(Collection<UUID> templateIds) {
		var templates = templateRepository.findAllById(templateIds);
		var collections = collectionRepository
				.findAllById(templates.stream().map(t -> t.getCollectionId()).distinct().toList())
				.stream().collect(Collectors.toMap(c -> c.getCollectionId(), Function.identity()));
		return templates.stream().map(t -> {
			var collection = collections.get(t.getCollectionId());
			return new TemplateAvailability(t.getTemplateId(), collection.getBrandId(),
					t.getPublishStatus() == TemplateStatus.PUBLISHED
							&& collection.getReleaseStatus() == CollectionStatus.PUBLISHED);
		}).collect(Collectors.toMap(TemplateAvailability::templateId, Function.identity()));
	}
}
