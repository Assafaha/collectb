package com.example.collectb.catalog.service;

import java.util.UUID;

/**
 * Port called inside the template-approval transaction, once the edition size is fixed. Whatever implements it
 * (the ADC context, via an adapter in platform-api) prepares serial allocation for the template. If it throws, the
 * approval rolls back with it. The Catalog knows nothing about ADCs.
 */
public interface TemplateApprovalHook {

	void onTemplateApproved(UUID templateId, int editionSize);
}
