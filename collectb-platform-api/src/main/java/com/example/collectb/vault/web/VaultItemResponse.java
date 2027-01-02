package com.example.collectb.vault.web;

import java.time.Instant;
import java.util.UUID;

import com.example.collectb.adc.model.AcquisitionType;
import com.example.collectb.adc.model.AssetStatus;
import com.example.collectb.adc.model.IssuanceStatus;
import com.example.collectb.adc.model.OwnershipStatus;
import com.example.collectb.adc.service.CardTransferService.Standing;
import com.example.collectb.adc.service.VaultItem;
import com.example.collectb.catalog.service.TemplateSummary;

public record VaultItemResponse(UUID adcId, UUID ownershipId, UUID templateId, UUID brandId, String brandName,
		String templateName, UUID collectionId, String collectionName, String rarity, Integer rarityLevel, Integer editionSize, long serial,
		IssuanceStatus issuanceStatus,
		AssetStatus assetStatus, OwnershipStatus ownershipStatus, AcquisitionType acquisitionType, Instant acquiredAt,
		boolean reserved, boolean transferConfirming) {

	static VaultItemResponse from(VaultItem item, TemplateSummary template, Standing standing, String brandName) {
		return new VaultItemResponse(item.adcId(), item.ownershipId(), item.templateId(), item.brandId(), brandName,
				template == null ? null : template.displayName(), template == null ? null : template.collectionId(),
				template == null ? null : template.collectionName(), template == null ? null : template.rarity(),
				template == null ? null : template.rarityLevel(), template == null ? null : template.editionSize(),
				item.serial(), item.issuanceStatus(), item.assetStatus(), item.ownershipStatus(),
				item.acquisitionType(), item.acquiredAt(), standing.reserved(), standing.confirming());
	}
}
