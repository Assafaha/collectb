package com.example.collectb.publiccatalog.web;

import java.util.Map;
import java.util.UUID;

import com.example.collectb.catalog.service.PublishedTemplate;

/**
 * A template as the public sees it. {@code mediaUrl} is a stable path on this API that redirects to the file, or
 * {@code null} when the template has no artwork.
 */
public record PublicTemplateResponse(UUID templateId, UUID collectionId, String templateCode, String displayName,
		String rarity, int editionSize, Map<String, String> traits, String mediaUrl, String mediaContentType) {

	static PublicTemplateResponse from(PublishedTemplate template) {
		return new PublicTemplateResponse(template.templateId(), template.collectionId(), template.templateCode(),
				template.displayName(), template.rarity(), template.editionSize(), template.traits(),
				template.mediaAssetId() == null ? null : "/api/v1/catalog/templates/" + template.templateId() + "/media",
				template.mediaContentType());
	}
}
