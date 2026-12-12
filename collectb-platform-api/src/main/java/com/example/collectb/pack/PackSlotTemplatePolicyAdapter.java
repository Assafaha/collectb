package com.example.collectb.pack;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.example.collectb.adc.service.EditionAllocationService;
import com.example.collectb.catalog.service.TemplateAvailabilityService;
import com.example.collectb.pack.service.PackSlotTemplatePolicy;

/** Combines what Catalog says about a template with what the serial pool says about its stock. */
@Component
public class PackSlotTemplatePolicyAdapter implements PackSlotTemplatePolicy {

	private final TemplateAvailabilityService templates;
	private final EditionAllocationService editions;

	public PackSlotTemplatePolicyAdapter(TemplateAvailabilityService templates, EditionAllocationService editions) {
		this.templates = templates;
		this.editions = editions;
	}

	@Override
	public Map<UUID, TemplateEligibility> evaluate(UUID brandId, Set<UUID> templateIds) {
		var found = templates.findByIds(templateIds);
		var inStock = editions.templatesWithFreeSerial(templateIds);
		return templateIds.stream().collect(Collectors.toMap(Function.identity(), id -> {
			var template = found.get(id);
			if (template == null || !template.brandId().equals(brandId)) {
				return TemplateEligibility.NOT_AVAILABLE;
			}
			if (!template.issuable()) {
				return TemplateEligibility.NOT_PUBLISHED;
			}
			return inStock.contains(id) ? TemplateEligibility.ELIGIBLE : TemplateEligibility.SOLD_OUT;
		}));
	}
}
