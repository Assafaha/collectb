package com.example.collectb.vault.web;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.collectb.adc.service.OpenedPack;
import com.example.collectb.catalog.service.TemplateSummary;

public record OpenedPackResponse(UUID packId, List<Card> cards) {

	public record Card(int position, UUID adcId, UUID templateId, String templateName, String rarity,
			Integer editionSize, long serial) {
	}

	static OpenedPackResponse from(OpenedPack pack, Map<UUID, TemplateSummary> templates) {
		return new OpenedPackResponse(pack.packId(), pack.cards().stream().map(card -> {
			TemplateSummary template = templates.get(card.templateId());
			return new Card(card.position(), card.adcId(), card.templateId(),
					template == null ? null : template.displayName(), template == null ? null : template.rarity(),
					template == null ? null : template.editionSize(), card.serial());
		}).toList());
	}
}
