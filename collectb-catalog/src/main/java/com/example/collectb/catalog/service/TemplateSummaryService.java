package com.example.collectb.catalog.service;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.catalog.repository.CollectibleTemplateRepository;

/**
 * Bulk lookup of template display facts. Internal, with no authorization of its own: the caller must only ask about
 * templates its user is entitled to see, for example those of ADCs that user owns.
 */
@Service
public class TemplateSummaryService {

	private final CollectibleTemplateRepository repository;

	public TemplateSummaryService(CollectibleTemplateRepository repository) {
		this.repository = repository;
	}

	/** Summaries by template id; unknown ids are simply absent. */
	@Transactional(readOnly = true)
	public Map<UUID, TemplateSummary> findByIds(Collection<UUID> templateIds) {
		return repository.findAllById(templateIds).stream()
				.map(t -> new TemplateSummary(t.getTemplateId(), t.getDisplayName(), t.getRarity(), t.getEditionSize()))
				.collect(Collectors.toMap(TemplateSummary::templateId, Function.identity()));
	}
}
