package com.example.collectb.pack.service;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.pack.entity.PackDefinition;
import com.example.collectb.pack.repository.PackDefinitionRepository;

/** Names of pack definitions, for showing a collector what they bought. */
@Service
public class PackNameQueryService {

	private final PackDefinitionRepository definitions;

	public PackNameQueryService(PackDefinitionRepository definitions) {
		this.definitions = definitions;
	}

	@Transactional(readOnly = true)
	public Map<UUID, String> namesOf(Collection<UUID> packDefinitionIds) {
		return definitions.findAllById(packDefinitionIds).stream()
				.collect(Collectors.toMap(PackDefinition::getPackDefinitionId, PackDefinition::getName));
	}
}
