package com.example.collectb.catalog.service;

import java.util.UUID;

/** The display facts about a template that other contexts may show next to something issued from it. */
public record TemplateSummary(UUID templateId, String displayName, String rarity, int editionSize) {
}
