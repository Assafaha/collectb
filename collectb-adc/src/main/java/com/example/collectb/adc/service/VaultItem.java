package com.example.collectb.adc.service;

import java.time.Instant;
import java.util.UUID;

import com.example.collectb.adc.model.AcquisitionType;
import com.example.collectb.adc.model.AssetStatus;
import com.example.collectb.adc.model.IssuanceStatus;
import com.example.collectb.adc.model.OwnershipStatus;

/**
 * One entry of a collector's Vault: an ADC with the open ownership interval that puts it there. A read model derived
 * from the ownership ledger on every read; it is never the ownership authority and is not stored.
 */
public record VaultItem(UUID adcId, UUID ownershipId, UUID templateId, UUID brandId, long serial,
		IssuanceStatus issuanceStatus, AssetStatus assetStatus, OwnershipStatus ownershipStatus,
		AcquisitionType acquisitionType, Instant acquiredAt) {
}
