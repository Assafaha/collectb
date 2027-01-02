package com.example.collectb.catalog.web;

import java.util.Map;
import java.util.UUID;

public record UpdateTemplateRequest(String templateCode, String displayName, UUID rarityId, int editionSize,
		UUID mediaAssetId,
		Map<String, String> traits) {
}
