package com.example.collectb.catalog.service;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.catalog.entity.CollectibleTemplate;
import com.example.collectb.catalog.repository.CollectibleTemplateRepository;
import com.example.collectb.catalog.repository.CollectionRepository;

/**
 * Bulk lookup of template display facts. Internal, with no authorization of its own: the caller must only ask about
 * templates its user is entitled to see, for example those of ADCs that user owns.
 */
@Service
public class TemplateSummaryService {

	private final CollectibleTemplateRepository repository;

	private final CollectionRepository collections;

	public TemplateSummaryService(CollectibleTemplateRepository repository, CollectionRepository collections) {
		this.repository = repository;
		this.collections = collections;
	}

	/** Summaries by template id; unknown ids are simply absent. */
	@Transactional(readOnly = true)
	public Map<UUID, TemplateSummary> findByIds(Collection<UUID> templateIds) {
		var found = repository.findAllById(templateIds);
		Map<UUID, String> names = collections
				.findAllById(found.stream().map(CollectibleTemplate::getCollectionId).distinct().toList())
				.stream()
				.collect(Collectors.toMap(c -> c.getCollectionId(), c -> c.getName()));
		return found.stream()
				.map(t -> new TemplateSummary(t.getTemplateId(), t.getDisplayName(), t.getRarity(),
						t.getRarityLevel() == null ? null : t.getRarityLevel().getSortOrder(), t.getEditionSize(),
						t.getCollectionId(), names.get(t.getCollectionId())))
				.collect(Collectors.toMap(TemplateSummary::templateId, Function.identity()));
	}
}
