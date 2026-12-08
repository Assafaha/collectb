package com.example.collectb.adc.service;

import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.adc.repository.OwnershipRecordRepository;

/**
 * The Vault read side (R-01). Internal: it does no authorization of its own, so the caller must pass the collector id
 * of the authenticated collector and never one taken from a request.
 */
@Service
public class VaultQueryService {

	private final OwnershipRecordRepository repository;

	public VaultQueryService(OwnershipRecordRepository repository) {
		this.repository = repository;
	}

	/** What the collector holds now, most recently acquired first. */
	@Transactional(readOnly = true)
	public Page<VaultItem> holdings(UUID collectorId, int page, int size) {
		return repository.findVaultItems(collectorId, PageRequest.of(page, size));
	}
}
