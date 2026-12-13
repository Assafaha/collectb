package com.example.collectb.pack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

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

	private UUID common() {
		return fixtures.rarity(brandId, "Common");
	}

	private static PackContent.Slot slot(int cards, PackContent.Option... options) {
		return new PackContent.Slot(cards, List.of(options));
	}

	private static PackContent.Option odds(UUID rarityId, int weightBp) {
		return new PackContent.Option(rarityId, weightBp);
	}

	private PackContent content(int cards, PackContent.Slot... slots) {
		return new PackContent("Starter", 499, "USD", null, null, collectionId, cards, List.of(slots));
	}

	/** One slot drawing {@code cards} commons. */
	private PackContent commons(int cards) {
		return content(cards, slot(cards, odds(common(), 10_000)));
	}

	private PackView draft() {
		return service.create(brandId, commons(1), as(author));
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
		assertThat(published.definition().getCardCount()).isEqualTo(1);

		service.retire(brandId, id(published), as(reviewer));

		assertThat(status(published)).isEqualTo(PackDefinitionStatus.RETIRED);
	}

	@Test
	void neitherTheAuthorNorTheLastEditorCanReview() {
		PackView pack = submitted();
		assertThatThrownBy(() -> review(author, pack, "APPROVE", null)).isInstanceOf(AccessDeniedException.class);

		as(author);
		PackView withdrawn = service.withdraw(brandId, id(pack));
		PackView edited = service.update(brandId, id(pack), commons(2),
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

		assertThatThrownBy(() -> service.update(brandId, id(published), commons(2), version, authentication))
				.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> service.delete(brandId, id(published))).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> service.submitForReview(brandId, id(published)))
				.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> service.withdraw(brandId, id(published))).isInstanceOf(IllegalStateException.class);

		PackView stored = service.get(brandId, id(published));
		assertThat(stored.definition().getVersion()).isEqualTo(version);
		assertThat(stored.slots().get(0).options()).singleElement()
				.satisfies(option -> assertThat(option.templateCount()).isEqualTo(2));
		// the templates were frozen at publish: a later one does not join the pack
		fixtures.template(collectionId, "PUBLISHED", 5);
		assertThat(service.get(brandId, id(published)).slots().get(0).options().get(0).templateCount()).isEqualTo(2);
	}

	@Test
	void theSetAndRaritiesMustBeTheBrandsOwn() {
		UUID otherBrand = fixtures.brand();
		UUID foreignSet = fixtures.collection(otherBrand, "PUBLISHED");
		UUID draftSet = fixtures.collection(brandId, "DRAFT");
		UUID foreignRarity = fixtures.rarity(otherBrand, "Theirs");
		Authentication authentication = as(author);
		var one = slot(1, odds(common(), 10_000));

		for (UUID set : new UUID[] {foreignSet, draftSet, UUID.randomUUID(), null}) {
			assertThatThrownBy(() -> service.create(brandId,
					new PackContent("Bad", 499, "USD", null, null, set, 1, List.of(one)), authentication))
					.isInstanceOf(IllegalArgumentException.class).hasMessage("the collection set is not available");
		}
		for (UUID rarity : new UUID[] {foreignRarity, UUID.randomUUID(), null}) {
			assertThatThrownBy(() -> service.create(brandId, content(1, slot(1, odds(rarity, 10_000))), authentication))
					.isInstanceOf(IllegalArgumentException.class)
					.hasMessage("a slot names a rarity that is not available");
		}
		assertThat(service.list(brandId)).isEmpty();
	}

	@Test
	void slotsMustAddUp() {
		UUID common = common();
		UUID rare = fixtures.rarity(brandId, "Rare");
		fixtures.template(collectionId, "PUBLISHED", 5, rare);
		fixtures.template(collectionId, "DRAFT", 0, rare);
		Authentication authentication = as(author);
		var all = odds(common, 10_000);
		List<PackContent> bad = List.of(
				content(0),
				content(1, slot(0, all)),
				content(1, slot(1)),
				content(1, slot(1, odds(common, 9_999))),
				content(1, slot(1, odds(common, 6_000), odds(rare, 4_001))),
				content(1, slot(1, odds(common, 5_000), odds(common, 5_000))),
				content(1, slot(1, odds(common, 10_000), odds(rare, 0))),
				content(2, slot(1, all)),
				content(51, slot(51, all)),
				// only two commons are published
				content(3, slot(3, all)),
				// one published rare: a second slot that could also draw it would be one too many
				content(2, slot(1, odds(rare, 10_000)), slot(1, odds(common, 9_000), odds(rare, 1_000))));
		for (PackContent content : bad) {
			assertThatThrownBy(() -> service.create(brandId, content, authentication)).as(content.toString())
					.isInstanceOf(IllegalArgumentException.class);
		}
		assertThatThrownBy(() -> service.create(brandId, new PackContent("Bad", 499, "EUR", null, null, collectionId, 1,
				commons(1).slots()), authentication)).isInstanceOf(IllegalArgumentException.class);

		PackView mixed = service.create(brandId,
				content(2, slot(1, odds(rare, 2_500), odds(common, 7_500)), slot(1, all)), authentication);
		assertThat(mixed.slots().get(0).options()).extracting(PackView.OptionView::rarityName, PackView.OptionView::weightBp,
				PackView.OptionView::templateCount).containsExactly(tuple("Common", 7_500, 2), tuple("Rare", 2_500, 1));
	}

	@Test
	void onlyTheSetsOwnCardsAreFrozenAndARetiredOneStopsCounting() {
		UUID elsewhere = fixtures.template(fixtures.collection(brandId, "PUBLISHED"), "PUBLISHED", 5);
		PackView published = publish(approved());
		assertThat(jdbc.queryForList("SELECT template_id FROM pack_template WHERE pack_definition_id = ?", UUID.class,
				id(published))).containsExactlyInAnyOrder(first, second).doesNotContain(elsewhere);

		jdbc.update("UPDATE collectible_template SET publish_status = 'RETIRED' WHERE template_id = ?", second);

		as(author);
		assertThat(service.get(brandId, id(published)).slots().get(0).options().get(0).templateCount()).isEqualTo(1);
	}

	@Test
	void editingSlotsAdvancesTheVersionAndAStaleReviewIsRefused() {
		PackView pack = draft();
		long seen = pack.definition().getVersion();
		// only the slots differ
		UUID rare = fixtures.rarity(brandId, "Rare");
		fixtures.template(collectionId, "PUBLISHED", 5, rare);
		PackView edited = service.update(brandId, id(pack), content(1, slot(1, odds(rare, 10_000))), seen, as(author));
		assertThat(edited.definition().getVersion()).isGreaterThan(seen);
		assertThat(edited.slots().get(0).options()).extracting(PackView.OptionView::rarityId).containsExactly(rare);

		PackView submitted = service.submitForReview(brandId, id(pack));
		assertThatThrownBy(() -> service.review(brandId, id(pack), "APPROVE", null, seen, as(reviewer)))
				.isInstanceOf(OptimisticLockingFailureException.class);
		PackView changes = review(reviewer, submitted, "REQUEST_CHANGES", "Too cheap");
		assertThat(changes.definition().getStatus()).isEqualTo(PackDefinitionStatus.CHANGES_REQUESTED);
	}

	@Test
	void aTemplateRetiredAfterApprovalBlocksPublishUntilThePackIsReworked() {
		PackView drafted = service.create(brandId, commons(2), as(author));
		PackView pack = review(reviewer, service.submitForReview(brandId, id(drafted)), "APPROVE", null);
		jdbc.update("UPDATE collectible_template SET publish_status = 'RETIRED' WHERE template_id = ?", second);
		assertThatThrownBy(() -> publish(pack)).isInstanceOf(IllegalStateException.class);

		as(author);
		PackView withdrawn = service.withdraw(brandId, id(pack));
		assertThat(withdrawn.definition().getApprovedByUserId()).isNull();
		service.update(brandId, id(pack), commons(1), withdrawn.definition().getVersion(), as(author));
		PackView resubmitted = service.submitForReview(brandId, id(pack));
		assertThat(publish(review(reviewer, resubmitted, "APPROVE", null)).definition().getStatus())
				.isEqualTo(PackDefinitionStatus.PUBLISHED);
	}

	@Test
	void aTemplateRetiredAfterDraftingBlocksSubmitAndApprove() {
		PackView draft = service.create(brandId, commons(2), as(author));
		PackView waiting = service.submitForReview(brandId,
				id(service.create(brandId, commons(2), as(author))));
		jdbc.update("UPDATE collectible_template SET publish_status = \u0027RETIRED\u0027 WHERE template_id = ?", second);
		as(author);
		assertThatThrownBy(() -> service.submitForReview(brandId, id(draft))).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> review(reviewer, waiting, "APPROVE", null)).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void counterEditionsCountAsStockUntilExhausted() {
		UUID promo = fixtures.rarity(brandId, "Promo");
		UUID open = fixtures.template(collectionId, "PUBLISHED", 0, promo);
		editions.provisionCounter(open, 2L);
		PackView pack = service.create(brandId, content(1, slot(1, odds(promo, 10_000))), as(author));
		PackView approved = review(reviewer, service.submitForReview(brandId, id(pack)), "APPROVE", null);
		jdbc.update("UPDATE edition_counter SET next_serial = 3 WHERE template_id = ?", open);
		assertThatThrownBy(() -> publish(approved)).isInstanceOf(IllegalStateException.class);
		jdbc.update("UPDATE edition_counter SET next_serial = 2 WHERE template_id = ?", open);
		assertThat(publish(approved).definition().getStatus()).isEqualTo(PackDefinitionStatus.PUBLISHED);
	}

	@Test
	void publishNeedsStockAnOpenSaleWindowAndAnActiveBrand() {
		UUID promo = fixtures.rarity(brandId, "Promo");
		UUID soldOut = fixtures.template(collectionId, "PUBLISHED", 1, promo);
		PackView pack = service.create(brandId, content(1, slot(1, odds(promo, 10_000))), as(author));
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
