package com.example.collectb.pack.service;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** What Catalog and the serial pool say about pool templates, implemented in the Platform API. */
public interface PackSlotTemplatePolicy {

	enum TemplateEligibility {
		ELIGIBLE,
		/** Published, but no serial is free right now. */
		SOLD_OUT,
		/** The brand's own template, but it or its collection is not published. */
		NOT_PUBLISHED,
		/** Unknown, or another brand's: the two are deliberately indistinguishable. */
		NOT_AVAILABLE
	}

	/** One entry for every id asked about. */
	Map<UUID, TemplateEligibility> evaluate(UUID brandId, Set<UUID> templateIds);
}
