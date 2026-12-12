package com.example.collectb.pack.web;

import java.time.Instant;
import java.util.UUID;

import com.example.collectb.pack.entity.PackDefinition;
import com.example.collectb.pack.model.PackDefinitionStatus;

public record PackSummaryResponse(UUID packDefinitionId, String name, long priceMinor, String currency,
		Instant saleStartsAt, Instant saleEndsAt, PackDefinitionStatus status, long version, Instant updatedAt) {

	static PackSummaryResponse from(PackDefinition pack) {
		return new PackSummaryResponse(pack.getPackDefinitionId(), pack.getName(), pack.getPriceMinor(),
				pack.getCurrency(), pack.getSaleStartsAt(), pack.getSaleEndsAt(), pack.getStatus(), pack.getVersion(),
				pack.getUpdatedAt());
	}
}
