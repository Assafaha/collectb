package com.example.collectb.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.example.collectb.catalog.entity.Collection;
import com.example.collectb.catalog.entity.CollectibleTemplate;
import com.example.collectb.catalog.model.CollectionStatus;
import com.example.collectb.catalog.model.TemplateStatus;
import com.example.collectb.catalog.repository.CollectionRepository;
import com.example.collectb.catalog.repository.CollectibleTemplateRepository;
import com.example.collectb.catalog.service.EditionCapacityExhaustedException;
import com.example.collectb.catalog.service.IssuableTemplate;
import com.example.collectb.catalog.service.IssuabilityService;
import com.example.collectb.catalog.service.TemplateNotFoundException;
import com.example.collectb.catalog.service.TemplateNotPublishedException;

/** CAT-08: a template is issuable only when it and its collection are PUBLISHED and editions remain. */
class IssuabilityServiceTest {

	private static final UUID BRAND = UUID.randomUUID();
	private static final UUID ACTOR = UUID.randomUUID();
	private static final UUID TEMPLATE_ID = UUID.randomUUID();

	private final CollectibleTemplateRepository templates = mock(CollectibleTemplateRepository.class);
	private final CollectionRepository collections = mock(CollectionRepository.class);
	private final IssuabilityService service = new IssuabilityService(templates, collections);

	@Test
	void publishedTemplateInPublishedCollectionWithCapacityIsReturnedWithRemainingEditions() {
		givenTemplate(TemplateStatus.PUBLISHED, CollectionStatus.PUBLISHED, 10);

		IssuableTemplate issuable = service.requireIssuable(TEMPLATE_ID, 3);

		assertThat(issuable.brandId()).isEqualTo(BRAND);
		assertThat(issuable.templateCode()).isEqualTo("CHAR-1");
		assertThat(issuable.editionSize()).isEqualTo(10);
		assertThat(issuable.remainingEditions()).isEqualTo(7);
		assertThat(issuable.metadataUri()).isEqualTo("ipfs://meta");
	}

	@Test
	void lastEditionIsStillIssuable() {
		givenTemplate(TemplateStatus.PUBLISHED, CollectionStatus.PUBLISHED, 10);

		assertThat(service.requireIssuable(TEMPLATE_ID, 9).remainingEditions()).isEqualTo(1);
	}

	@Test
	void unknownTemplateIsNotFound() {
		when(templates.findById(any())).thenReturn(Optional.empty());

		assertThatThrownBy(() -> service.requireIssuable(TEMPLATE_ID, 0))
				.isInstanceOf(TemplateNotFoundException.class);
	}

	@Test
	void templateThatIsNotPublishedIsRejected() {
		for (TemplateStatus status : TemplateStatus.values()) {
			if (status == TemplateStatus.PUBLISHED) {
				continue;
			}
			givenTemplate(status, CollectionStatus.PUBLISHED, 10);
			assertThatThrownBy(() -> service.requireIssuable(TEMPLATE_ID, 0))
					.as("template status %s", status)
					.isInstanceOf(TemplateNotPublishedException.class);
		}
	}

	@Test
	void templateInACollectionThatIsNotPublishedIsRejected() {
		for (CollectionStatus status : CollectionStatus.values()) {
			if (status == CollectionStatus.PUBLISHED) {
				continue;
			}
			givenTemplate(TemplateStatus.PUBLISHED, status, 10);
			assertThatThrownBy(() -> service.requireIssuable(TEMPLATE_ID, 0))
					.as("collection status %s", status)
					.isInstanceOf(TemplateNotPublishedException.class);
		}
	}

	@Test
	void fullyIssuedEditionIsRejectedAsCapacityExhausted() {
		givenTemplate(TemplateStatus.PUBLISHED, CollectionStatus.PUBLISHED, 10);

		assertThatThrownBy(() -> service.requireIssuable(TEMPLATE_ID, 10))
				.isInstanceOf(EditionCapacityExhaustedException.class);
		assertThatThrownBy(() -> service.requireIssuable(TEMPLATE_ID, 11))
				.isInstanceOf(EditionCapacityExhaustedException.class);
	}

	@Test
	void notPublishedIsReportedBeforeCapacityExhausted() {
		givenTemplate(TemplateStatus.RETIRED, CollectionStatus.PUBLISHED, 10);

		assertThatThrownBy(() -> service.requireIssuable(TEMPLATE_ID, 10))
				.isInstanceOf(TemplateNotPublishedException.class);
	}

	@Test
	void negativeIssuedCountIsAProgrammingError() {
		assertThatThrownBy(() -> service.requireIssuable(TEMPLATE_ID, -1))
				.isInstanceOf(IllegalArgumentException.class);
	}

	private void givenTemplate(TemplateStatus templateStatus, CollectionStatus collectionStatus, int editionSize) {
		Collection collection = new Collection(BRAND, "SET-1", "Set", null, null, null, ACTOR);
		collection.transition(collectionStatus, null, Instant.now(), null);
		CollectibleTemplate template = new CollectibleTemplate(null, null, "CHAR-1", "Charizard", "RARE", editionSize,
				"1.0", "ipfs://meta", null, Map.of(), ACTOR);
		template.transition(templateStatus, null, Instant.now(), null);
		when(templates.findById(any())).thenReturn(Optional.of(template));
		when(collections.findById(any())).thenReturn(Optional.of(collection));
	}
}
