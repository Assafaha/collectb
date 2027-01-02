package com.example.collectb.adc.service;

import java.util.UUID;

/**
 * Port the issuance flow uses to confirm a template may be issued from: it exists, and both the template and its
 * collection are PUBLISHED. Implemented in platform-api over the Catalog's issuability policy, so this module never
 * depends on Catalog. Edition capacity is deliberately not checked here: it is enforced exactly by
 * {@link EditionAllocationService}, which is the authority on how many serials are left.
 */
public interface IssuableTemplatePort {

	/** @throws TemplateNotIssuableException if the template is missing, another brand's (said as missing) or not published */
	IssuableTemplateInfo requireIssuable(UUID templateId, UUID brandId);

	/** The facts issuance needs, copied out of the Catalog. */
	record IssuableTemplateInfo(UUID templateId, UUID brandId, int editionSize) {
	}
}
