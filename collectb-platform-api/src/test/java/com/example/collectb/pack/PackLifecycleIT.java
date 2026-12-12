package com.example.collectb.pack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.service.EditionAllocationService;
import com.example.collectb.pack.model.PackDefinitionStatus;
import com.example.collectb.pack.service.PackContent;
import com.example.collectb.pack.service.PackDefinitionService;
import com.example.collectb.pack.service.PackView;

/** PK-11: the pack definition lifecycle, its validation rules, independent review and MFA. */
@SpringBootTest(properties = "collectb.catalog.allow-development-mfa-bypass=false")
@Import(PostgresTestcontainerConfiguration.class)
class PackLifecycleIT {

	@Autowired
	private PackDefinitionService service;
	@Autowired
	private EditionAllocationService editions;
	@Autowired
	private JdbcTemplate jdbc;

	private PackFixtures fixtures;
	private UUID brandId;
	private UUID collectionId;
	private UUID first;
	private UUID second;
	private PackFixtures.Actor author;
	private PackFixtures.Actor reviewer;

	@BeforeEach
	void setUp() {
		fixtures = new PackFixtures(jdbc, editions);
		brandId = fixtures.brand();
		collectionId = fixtures.collection(brandId, "PUBLISHED");
		first = fixtures.template(collectionId, "PUBLISHED", 5);
		second = fixtures.template(collectionId, "PUBLISHED", 5);
		author = fixtures.actor(brandId, "BRAND_ADMIN");
		reviewer = fixtures.actor(brandId, "BRAND_ADMIN");
	}

	@AfterEach
	void cleanUp() {
		SecurityContextHolder.clearContext();
		fixtures.cleanUp();
	}

	private Authentication as(PackFixtures.Actor actor) {
		return as(actor, "mfa");
	}

	private Authentication as(PackFixtures.Actor actor, String authStrength) {
		Authentication authentication = actor.authentication(authStrength);
		SecurityContextHolder.getContext().setAuthentication(authentication);
		return authentication;
	}

	private PackContent content(UUID... pool) {
		return new PackContent("Starter", 499, "USD", null, null,
				List.of(new PackContent.Slot("COMMON", 1, List.of(pool))));
	}

	private PackView draft() {
		return service.create(brandId, content(first, second), as(author));
	}

	private PackView submitted() {
		UUID id = draft().definition().getPackDefinitionId();
		return service.submitForReview(brandId, id);
	}

	private PackView approved() {
		PackView pack = submitted();
		return review(reviewer, pack, "APPROVE", null);
	}

	private PackView review(PackFixtures.Actor actor, PackView pack, String decision, String comment) {
		return service.review(brandId, id(pack), decision, comment, pack.definition().getVersion(), as(actor));
	}

	private PackView publish(PackView pack) {
		return service.publish(brandId, id(pack), pack.definition().getVersion(), as(reviewer));
	}

	private static UUID id(PackView pack) {
		return pack.definition().getPackDefinitionId();
	}

	private PackDefinitionStatus status(PackView pack) {
		as(author);
		return service.get(brandId, id(pack)).definition().getStatus();
	}

	@Test
	void aPackGoesFromDraftToRetired() {
		PackView published = publish(approved());
		assertThat(published.definition().getStatus()).isEqualTo(PackDefinitionStatus.PUBLISHED);
		assertThat(published.packSize()).isEqualTo(1);

		service.retire(brandId, id(published), as(reviewer));

		assertThat(status(published)).isEqualTo(PackDefinitionStatus.RETIRED);
	}

	@Test
	void neitherTheAuthorNorTheLastEditorCanReview() {
		PackView pack = submitted();
		assertThatThrownBy(() -> review(author, pack, "APPROVE", null)).isInstanceOf(AccessDeniedException.class);

		as(author);
		PackView withdrawn = service.withdraw(brandId, id(pack));
		PackView edited = service.update(brandId, id(pack), content(first),
				withdrawn.definition().getVersion(), as(reviewer));
		PackView resubmitted = service.submitForReview(brandId, id(edited));
		assertThatThrownBy(() -> review(reviewer, resubmitted, "APPROVE", null))
				.isInstanceOf(AccessDeniedException.class);
		assertThat(status(pack)).isEqualTo(PackDefinitionStatus.READY_FOR_REVIEW);
	}

	@Test
	void reviewPublishAndRetireNeedMfa() {
		PackView pack = submitted();
		for (String strength : new String[] {"pwd", null}) {
			assertThatThrownBy(() -> service.review(brandId, id(pack), "APPROVE", null,
					pack.definition().getVersion(), as(reviewer, strength))).isInstanceOf(AccessDeniedException.class);
		}
		PackView approved = review(reviewer, pack, "APPROVE", null);
		assertThatThrownBy(() -> service.publish(brandId, id(approved), approved.definition().getVersion(),
				as(reviewer, "pwd"))).isInstanceOf(AccessDeniedException.class);
		assertThat(status(pack)).isEqualTo(PackDefinitionStatus.APPROVED);

		PackView published = publish(approved);
		assertThatThrownBy(() -> service.retire(brandId, id(published), as(reviewer, "pwd")))
				.isInstanceOf(AccessDeniedException.class);
		assertThat(status(pack)).isEqualTo(PackDefinitionStatus.PUBLISHED);
	}

	@Test
	void aPublishedPackCannotBeChanged() {
		PackView published = publish(approved());
		long version = published.definition().getVersion();
		Authentication authentication = as(author);

		assertThatThrownBy(() -> service.update(brandId, id(published), content(first), version, authentication))
				.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> service.delete(brandId, id(published))).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> service.submitForReview(brandId, id(published)))
				.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> service.withdraw(brandId, id(published))).isInstanceOf(IllegalStateException.class);

		PackView stored = service.get(brandId, id(published));
		assertThat(stored.definition().getVersion()).isEqualTo(version);
		assertThat(stored.slots().get(0).templateIds()).containsExactlyInAnyOrder(first, second);
	}

	@Test
	void foreignUnknownAndUnpublishedTemplatesAreRejected() {
		UUID otherBrand = fixtures.brand();
		UUID foreignDraft = fixtures.template(fixtures.collection(otherBrand, "PUBLISHED"), "DRAFT", 0);
		UUID ownDraft = fixtures.template(collectionId, "DRAFT", 0);
		UUID retired = fixtures.template(collectionId, "RETIRED", 5);
		UUID inDraftCollection = fixtures.template(fixtures.collection(brandId, "DRAFT"), "PUBLISHED", 5);
		Authentication authentication = as(author);

		for (UUID bad : new UUID[] {ownDraft, retired, inDraftCollection}) {
			assertThatThrownBy(() -> service.create(brandId, content(bad), authentication))
					.isInstanceOf(IllegalArgumentException.class).hasMessage("template " + bad + " is not published");
		}
		for (UUID bad : new UUID[] {foreignDraft, UUID.randomUUID()}) {
			assertThatThrownBy(() -> service.create(brandId, content(bad), authentication))
					.isInstanceOf(IllegalArgumentException.class).hasMessage("template " + bad + " is not available");
		}
		assertThat(service.list(brandId)).isEmpty();
	}

	@Test
	void slotsMustAddUp() {
		Authentication authentication = as(author);
		List<List<PackContent.Slot>> bad = List.of(
				List.of(),
				List.of(new PackContent.Slot(null, 0, List.of(first))),
				List.of(new PackContent.Slot(null, 2, List.of(first))),
				List.of(new PackContent.Slot(null, 1, List.of(first)), new PackContent.Slot(null, 1, List.of(first))),
				List.of(new PackContent.Slot(null, 51, List.of(first))));
		for (List<PackContent.Slot> slots : bad) {
			assertThatThrownBy(() -> service.create(brandId,
					new PackContent("Bad", 499, "USD", null, null, slots), authentication))
					.isInstanceOf(IllegalArgumentException.class);
		}
		assertThatThrownBy(() -> service.create(brandId, new PackContent("Bad", 499, "EUR", null, null,
				content(first).slots()), authentication)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void editingSlotsAdvancesTheVersionAndAStaleReviewIsRefused() {
		PackView pack = draft();
		long seen = pack.definition().getVersion();
		// only the slots differ
		PackView edited = service.update(brandId, id(pack), content(second), seen, as(author));
		assertThat(edited.definition().getVersion()).isGreaterThan(seen);
		assertThat(edited.slots().get(0).templateIds()).containsExactly(second);

		PackView submitted = service.submitForReview(brandId, id(pack));
		assertThatThrownBy(() -> service.review(brandId, id(pack), "APPROVE", null, seen, as(reviewer)))
				.isInstanceOf(OptimisticLockingFailureException.class);
		PackView changes = review(reviewer, submitted, "REQUEST_CHANGES", "Too cheap");
		assertThat(changes.definition().getStatus()).isEqualTo(PackDefinitionStatus.CHANGES_REQUESTED);
	}

	@Test
	void aTemplateRetiredAfterApprovalBlocksPublishUntilThePackIsReworked() {
		PackView pack = approved();
		jdbc.update("UPDATE collectible_template SET publish_status = 'RETIRED' WHERE template_id = ?", second);
		assertThatThrownBy(() -> publish(pack)).isInstanceOf(IllegalStateException.class);

		as(author);
		PackView withdrawn = service.withdraw(brandId, id(pack));
		assertThat(withdrawn.definition().getApprovedByUserId()).isNull();
		service.update(brandId, id(pack), content(first), withdrawn.definition().getVersion(), as(author));
		PackView resubmitted = service.submitForReview(brandId, id(pack));
		assertThat(publish(review(reviewer, resubmitted, "APPROVE", null)).definition().getStatus())
				.isEqualTo(PackDefinitionStatus.PUBLISHED);
	}

	@Test
	void aTemplateRetiredAfterDraftingBlocksSubmitAndApprove() {
		PackView draft = draft();
		PackView waiting = submitted();
		jdbc.update("UPDATE collectible_template SET publish_status = \u0027RETIRED\u0027 WHERE template_id = ?", second);
		as(author);
		assertThatThrownBy(() -> service.submitForReview(brandId, id(draft))).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> review(reviewer, waiting, "APPROVE", null)).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void counterEditionsCountAsStockUntilExhausted() {
		UUID open = fixtures.template(collectionId, "PUBLISHED", 0);
		editions.provisionCounter(open, 2L);
		PackView pack = service.create(brandId, content(open), as(author));
		PackView approved = review(reviewer, service.submitForReview(brandId, id(pack)), "APPROVE", null);
		jdbc.update("UPDATE edition_counter SET next_serial = 3 WHERE template_id = ?", open);
		assertThatThrownBy(() -> publish(approved)).isInstanceOf(IllegalStateException.class);
		jdbc.update("UPDATE edition_counter SET next_serial = 2 WHERE template_id = ?", open);
		assertThat(publish(approved).definition().getStatus()).isEqualTo(PackDefinitionStatus.PUBLISHED);
	}

	@Test
	void publishNeedsStockAnOpenSaleWindowAndAnActiveBrand() {
		UUID soldOut = fixtures.template(collectionId, "PUBLISHED", 1);
		PackView pack = service.create(brandId, content(soldOut), as(author));
		PackView approved = review(reviewer, service.submitForReview(brandId, id(pack)), "APPROVE", null);
		jdbc.update("DELETE FROM edition_serial WHERE template_id = ?", soldOut);
		assertThatThrownBy(() -> publish(approved)).isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("stock");

		PackView other = approved();
		jdbc.update("UPDATE pack_definition SET sale_ends_at = ? WHERE pack_definition_id = ?",
				java.sql.Timestamp.from(Instant.now().minusSeconds(60)), id(other));
		assertThatThrownBy(() -> publish(other)).isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("past");

		PackView third = approved();
		jdbc.update("UPDATE brand SET license_status = 'SUSPENDED' WHERE brand_id = ?", brandId);
		assertThatThrownBy(() -> publish(third)).isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("ACTIVE");
	}
}
