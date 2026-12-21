package com.example.collectb.cardmetadata;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.example.collectb.adc.service.CardTemplateFactsPort;
import com.example.collectb.catalog.service.TemplateCardFacts;
import com.example.collectb.catalog.service.TemplateCardFactsService;

/**
 * The card metadata file's view of a template (CAT-09) over the Catalog. The artwork address is the CDN address of the
 * template's media asset. A template whose artwork has none gets the public catalog's artwork route as a development
 * stand-in, which stops working when the template is retired; production must register a CDN address for the artwork.
 */
@Component
class CardTemplateFactsAdapter implements CardTemplateFactsPort {

	private final TemplateCardFactsService catalog;
	private final String publicApiUrl;

	CardTemplateFactsAdapter(TemplateCardFactsService catalog,
			@Value("${collectb.card-metadata.public-api-url:http://127.0.0.1:8080}") String publicApiUrl) {
		this.catalog = catalog;
		this.publicApiUrl = publicApiUrl.endsWith("/") ? publicApiUrl.substring(0, publicApiUrl.length() - 1)
				: publicApiUrl;
	}

	@Override
	public Facts facts(UUID templateId) {
		TemplateCardFacts facts = catalog.facts(templateId)
				.orElseThrow(() -> new CardFactsUnavailableException(templateId));
		String image = facts.imageUri() != null ? facts.imageUri()
				: publicApiUrl + "/api/v1/catalog/templates/" + templateId + "/media";
		return new Facts(facts.templateId(), facts.brandId(), facts.collectionName(), facts.collectionDescription(),
				facts.displayName(), facts.rarityName(), facts.editionSize(), facts.traits(), image);
	}
}
