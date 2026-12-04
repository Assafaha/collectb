package com.example.collectb.adc;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.collectb.adc.service.EditionAllocationService;
import com.example.collectb.catalog.service.TemplateApprovalHook;

/** Connects Catalog's template approval to ADC serial provisioning (decision D-01), in the approval transaction. */
@Component
public class TemplateApprovalEditionAdapter implements TemplateApprovalHook {

	private final EditionAllocationService editionAllocationService;

	public TemplateApprovalEditionAdapter(EditionAllocationService editionAllocationService) {
		this.editionAllocationService = editionAllocationService;
	}

	@Override
	public void onTemplateApproved(UUID templateId, int editionSize) {
		editionAllocationService.provisionEdition(templateId, editionSize);
	}
}
