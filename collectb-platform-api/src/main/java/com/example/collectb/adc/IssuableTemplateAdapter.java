package com.example.collectb.adc;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.collectb.adc.service.IssuableTemplatePort;
import com.example.collectb.adc.service.TemplateNotIssuableException;
import com.example.collectb.catalog.service.IssuabilityPolicy;
import com.example.collectb.catalog.service.IssuableTemplate;
import com.example.collectb.catalog.service.TemplateNotFoundException;
import com.example.collectb.catalog.service.TemplateNotPublishedException;

/** ADC-side template check (A-06) over the Catalog issuability policy; capacity is left to serial allocation. */
@Component
public class IssuableTemplateAdapter implements IssuableTemplatePort {

	private final IssuabilityPolicy issuabilityPolicy;

	public IssuableTemplateAdapter(IssuabilityPolicy issuabilityPolicy) {
		this.issuabilityPolicy = issuabilityPolicy;
	}

	@Override
	public IssuableTemplateInfo requireIssuable(UUID templateId, UUID brandId) {
		try {
			// alreadyIssued is 0 on purpose: the Catalog only gates on status here; EditionAllocationService owns capacity.
			IssuableTemplate template = issuabilityPolicy.requireIssuable(templateId, brandId, 0);
			return new IssuableTemplateInfo(template.templateId(), template.brandId(), template.editionSize());
		}
		catch (TemplateNotFoundException e) {
			throw new TemplateNotIssuableException(templateId, TemplateNotIssuableException.Reason.NOT_FOUND);
		}
		catch (TemplateNotPublishedException e) {
			throw new TemplateNotIssuableException(templateId, TemplateNotIssuableException.Reason.NOT_PUBLISHED);
		}
	}
}
