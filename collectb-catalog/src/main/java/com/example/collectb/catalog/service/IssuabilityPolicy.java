package com.example.collectb.catalog.service;

import java.util.UUID;

/**
 * Port the issuance flow calls to learn whether a template may be issued from. The Catalog knows nothing about ADCs:
 * the caller owns the count of editions already issued and passes it in, so edition allocation stays with the
 * issuing module (which must still allocate serials concurrency-safely and idempotently).
 *
 * <p>This is an internal, system-to-system check with no end-user authorization of its own; the caller authorizes
 * the issuance request.
 */
public interface IssuabilityPolicy {

	/**
	 * Returns the template if it can be issued from now.
	 *
	 * @param templateId   the template to issue from
	 * @param brandId      the brand that issues
	 * @param alreadyIssued number of editions of this template already issued (never negative)
	 * @throws TemplateNotFoundException         no such template, or it is another brand's, whatever its status
	 * @throws TemplateNotPublishedException     the template or its collection is not PUBLISHED
	 * @throws EditionCapacityExhaustedException the whole edition has already been issued
	 */
	IssuableTemplate requireIssuable(UUID templateId, UUID brandId, long alreadyIssued);
}
