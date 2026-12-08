package com.example.collectb.vault.web;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.Page;

import com.example.collectb.adc.service.VaultItem;
import com.example.collectb.catalog.service.TemplateSummary;

public record VaultPageResponse(List<VaultItemResponse> items, int page, int size, long totalItems, int totalPages) {

	static VaultPageResponse from(Page<VaultItem> holdings, Map<UUID, TemplateSummary> templates) {
		return new VaultPageResponse(
				holdings.stream().map(item -> VaultItemResponse.from(item, templates.get(item.templateId()))).toList(),
				holdings.getNumber(), holdings.getSize(), holdings.getTotalElements(), holdings.getTotalPages());
	}
}
