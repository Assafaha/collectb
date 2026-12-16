package com.example.collectb.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.service.EditionAllocationService;
import com.example.collectb.commerce.model.OrderStatus;
import com.example.collectb.commerce.service.BuyerNotEligibleException;
import com.example.collectb.commerce.service.CheckoutHoldService;
import com.example.collectb.commerce.service.CheckoutIdempotencyConflictException;
import com.example.collectb.commerce.service.HoldLimitExceededException;
import com.example.collectb.commerce.service.HoldOrder;
import com.example.collectb.commerce.service.HoldRateLimitExceededException;
import com.example.collectb.commerce.service.OrderNotCancellableException;
import com.example.collectb.commerce.service.OrderNotFoundException;
import com.example.collectb.commerce.service.PackNotOfferableException;
import com.example.collectb.commerce.service.PackSoldOutException;
import com.example.collectb.pack.PackFixtures;
import com.example.collectb.pack.PackFixtures.Slot;
import com.example.collectb.pack.service.PackOfferabilityService;

/** PK-21: a checkout hold is atomic, idempotent by key, and gives its serials back when it ends without a sale. */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false", "collectb.pack-mint.enabled=false" })
@Import(PostgresTestcontainerConfiguration.class)
class CheckoutHoldIT {

	@Autowired
	private CheckoutHoldService holds;
	@Autowired
	private PackOfferabilityService offers;
	@Autowired
	private EditionAllocationService editions;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private TransactionTemplate tx;

	private PackFixtures fixtures;
	private UUID brandId;
	private UUID collectionId;
	private final List<UUID> collectors = new ArrayList<>();

	@BeforeEach
	void setUp() {
		fixtures = new PackFixtures(jdbc, editions);
		brandId = fixtures.brand();
		collectionId = fixtures.collection(brandId, "PUBLISHED");
	}

	@AfterEach
	void cleanUp() {
		jdbc.update("DELETE FROM brand_commercial_terms WHERE brand_id = ? AND NOT EXISTS "
				+ "(SELECT 1 FROM purchase_order WHERE brand_id = ?)", brandId, brandId);
		jdbc.update("DELETE FROM purchase_order WHERE brand_id = ?", brandId);
		jdbc.update("DELETE FROM brand_commercial_terms WHERE brand_id = ?", brandId);
		fixtures.cleanUp();
		collectors.forEach(id -> jdbc.update("DELETE FROM collector WHERE collector_id = ?", id));
		collectors.clear();
	}

	private UUID buyer() {
		UUID id = UUID.randomUUID();
		jdbc.update("INSERT INTO collector (collector_id, user_id, display_name, birth_date, age_confirmed_at, country, region) VALUES (?, ?, 'Buyer', DATE '1990-01-01', now(), 'US', 'NY')", id,
				fixtures.user());
		collectors.add(id);
		return id;
	}

	private UUID template(int stock) {
		return fixtures.template(collectionId, "PUBLISHED", stock);
	}

	private UUID pack(Slot... slots) {
		return fixtures.pack(brandId, collectionId, "PUBLISHED", null, null, slots);
	}

	private HoldOrder hold(UUID buyer, UUID pack) {
		return holds.hold(buyer, pack, UUID.randomUUID().toString()).order();
	}

	private long free(UUID templateId) {
		return jdbc.queryForObject("SELECT count(*) FROM edition_serial WHERE template_id = ? AND status = 'FREE'",
				Long.class, templateId);
	}

	private long packs() {
		return jdbc.queryForObject("SELECT count(*) FROM pack WHERE brand_id = ?", Long.class, brandId);
	}

	private String packStatus(UUID packId) {
		return jdbc.queryForObject("SELECT pack_status FROM pack WHERE pack_id = ?", String.class, packId);
	}

	/** Runs both calls at the same moment and returns what each did: an order or an exception. */
	private List<Object> race(java.util.concurrent.Callable<?> first, java.util.concurrent.Callable<?> second)
			throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(2);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<?>> futures = new ArrayList<>();
		for (var call : List.of(first, second)) {
			futures.add(pool.submit(() -> {
				start.await();
				return call.call();
			}));
		}
		start.countDown();
		List<Object> outcomes = new ArrayList<>();
		for (Future<?> future : futures) {
			try {
				outcomes.add(future.get(30, TimeUnit.SECONDS));
			}
			catch (ExecutionException ex) {
				outcomes.add(ex.getCause());
			}
		}
		pool.shutdown();
		return outcomes;
	}

	@Test
	void twoBuyersCannotBothTakeTheLastPack() throws Exception {
		for (int round = 0; round < 10; round++) {
			UUID common = template(1);
			UUID rare = template(1);
			UUID definition = pack(new Slot(1, common), new Slot(1, rare));
			UUID one = buyer();
			UUID two = buyer();
			long before = packs();

			List<Object> outcomes = race(() -> holds.hold(one, definition, "k").order(),
					() -> holds.hold(two, definition, "k").order());

			assertThat(outcomes).filteredOn(o -> o instanceof HoldOrder).hasSize(1);
			assertThat(outcomes).filteredOn(o -> o instanceof PackSoldOutException).hasSize(1);
			assertThat(packs()).isEqualTo(before + 1);
			assertThat(free(common)).isZero();
			assertThat(free(rare)).isZero();
		}
	}

	@Test
	void theSameKeyReturnsTheSameHold() {
		UUID template = template(3);
		UUID definition = pack(new Slot(1, template));
		UUID other = pack(new Slot(1, template(3)));
		UUID buyer = buyer();
		var first = holds.hold(buyer, definition, "key-1");

		var again = holds.hold(buyer, definition, " key-1 ");

		assertThat(first.replayed()).isFalse();
		assertThat(again.replayed()).isTrue();
		assertThat(again.order()).isEqualTo(first.order());
		assertThat(free(template)).isEqualTo(2);
		assertThatThrownBy(() -> holds.hold(buyer, other, "key-1"))
				.isInstanceOf(CheckoutIdempotencyConflictException.class);

		jdbc.update("UPDATE pack_definition SET status = 'RETIRED', retired_by_user_id = ?, retired_at = now() "
				+ "WHERE pack_definition_id = ?", fixtures.user(), definition);
		assertThat(holds.hold(buyer, definition, "key-1").order()).isEqualTo(first.order());
		assertThatThrownBy(() -> hold(buyer, definition)).isInstanceOf(PackNotOfferableException.class);
	}

	@Test
	void theSameKeySentTwiceAtOnceMakesOneHold() throws Exception {
		UUID template = template(5);
		UUID definition = pack(new Slot(1, template));
		UUID buyer = buyer();

		List<Object> outcomes = race(() -> holds.hold(buyer, definition, "same").order(),
				() -> holds.hold(buyer, definition, "same").order());

		assertThat(outcomes).hasSize(2).allMatch(o -> o instanceof HoldOrder);
		assertThat(outcomes.get(0)).isEqualTo(outcomes.get(1));
		assertThat(packs()).isEqualTo(1);
		assertThat(free(template)).isEqualTo(4);
	}

	@Test
	void anExpiredHoldGivesItsCapacityBack() {
		UUID template = template(1);
		UUID definition = pack(new Slot(1, template));
		HoldOrder held = hold(buyer(), definition);
		assertThat(offers.evaluate(definition)).isEqualTo(PackOfferabilityService.Offerability.SOLD_OUT);

		holds.releaseExpired(held.expiresAt().minusSeconds(1));
		assertThat(free(template)).isZero();

		holds.releaseExpired(held.expiresAt());
		holds.releaseExpired(held.expiresAt());

		assertThat(jdbc.queryForObject("SELECT status FROM purchase_order WHERE order_id = ?", String.class,
				held.orderId())).isEqualTo("EXPIRED");
		assertThat(packStatus(held.packId())).isEqualTo("RELEASED");
		assertThat(free(template)).isEqualTo(1);
		assertThat(hold(buyer(), definition).status()).isEqualTo(OrderStatus.HELD);
	}

	@Test
	void theHoldLastsTheDefaultTimeWithoutBrandTerms() {
		Instant before = Instant.now();

		HoldOrder held = hold(buyer(), pack(new Slot(1, template(1))));

		assertThat(held.brandTermsId()).isNull();
		assertThat(held.platformFeeBps()).isNull();
		assertThat(held.expiresAt()).isBetween(before.plus(10, ChronoUnit.MINUTES).minusSeconds(1),
				Instant.now().plus(10, ChronoUnit.MINUTES));
	}

	@Test
	void theHoldSnapshotsTheBrandTermsAndThePrice() {
		UUID termsId = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO brand_commercial_terms (terms_id, brand_id, effective_from, hold_minutes, platform_fee_bps,
					payout_schedule, payout_currency, minimum_payout_minor, reserve_days, created_by_user_id, created_at)
				VALUES (?, ?, now() - interval '1 day', 25, 750, 'MONTHLY', 'USD', 1000, 14, ?, now())
				""", termsId, brandId, fixtures.user());
		UUID definition = pack(new Slot(1, template(1)));
		Instant before = Instant.now();

		HoldOrder held = hold(buyer(), definition);
		jdbc.update("UPDATE pack_definition SET price_minor = 999 WHERE pack_definition_id = ?", definition);

		assertThat(held.brandTermsId()).isEqualTo(termsId);
		assertThat(held.platformFeeBps()).isEqualTo(750);
		assertThat(held.expiresAt()).isBetween(before.plus(25, ChronoUnit.MINUTES).minusSeconds(1),
				Instant.now().plus(25, ChronoUnit.MINUTES));
		assertThat(jdbc.queryForObject("SELECT price_minor FROM purchase_order WHERE order_id = ?", Long.class,
				held.orderId())).isEqualTo(499);
	}

	@Test
	void aSlotWithSeveralRaritiesHoldsAndRunsShortWithoutChangingTheOdds() {
		UUID rare = fixtures.rarity(brandId, "Rare");
		UUID ultra = fixtures.rarity(brandId, "Ultra Rare");
		List<UUID> rares = List.of(fixtures.template(collectionId, "PUBLISHED", 9, rare),
				fixtures.template(collectionId, "PUBLISHED", 9, rare));
		UUID onlyUltra = fixtures.template(collectionId, "PUBLISHED", 1, ultra);
		UUID definition = fixtures.pack(brandId, collectionId, "PUBLISHED", null, null);
		UUID slotId = UUID.randomUUID();
		jdbc.update("INSERT INTO pack_slot (pack_slot_id, pack_definition_id, slot_order, item_count) "
				+ "VALUES (?, ?, 1, 1)", slotId, definition);
		jdbc.update("INSERT INTO pack_slot_rarity (pack_slot_id, rarity_id, weight_bp) VALUES (?, ?, 7000), (?, ?, 3000)",
				slotId, rare, slotId, ultra);
		for (UUID templateId : List.of(rares.get(0), rares.get(1), onlyUltra)) {
			jdbc.update("INSERT INTO pack_template (pack_definition_id, template_id, rarity_id) "
					+ "SELECT ?, template_id, rarity_id FROM collectible_template WHERE template_id = ?", definition,
					templateId);
		}

		HoldOrder held = hold(buyer(), definition);
		assertThat(jdbc.queryForList("SELECT template_id FROM pack_slot_item WHERE pack_id = ?", UUID.class,
				held.packId())).hasSize(1).isSubsetOf(rares.get(0), rares.get(1), onlyUltra);

		jdbc.update("DELETE FROM edition_serial WHERE template_id = ?", onlyUltra);
		assertThat(offers.evaluate(definition)).isEqualTo(PackOfferabilityService.Offerability.SOLD_OUT);
		assertThatThrownBy(() -> hold(buyer(), definition)).isInstanceOf(PackSoldOutException.class);
	}

	@Test
	void thePackRecordsTheExactSerialsItReserved() {
		UUID first = template(2);
		UUID second = template(2);
		UUID third = template(2);

		HoldOrder held = hold(buyer(), pack(new Slot(2, first, second, third)));

		assertThat(jdbc.queryForList("SELECT template_id::text || ':' || serial FROM pack_slot_item "
				+ "WHERE pack_id = ? ORDER BY 1", String.class, held.packId()))
				.hasSize(2)
				.containsExactlyElementsOf(jdbc.queryForList("SELECT template_id::text || ':' || serial "
						+ "FROM edition_serial WHERE pack_id = ? AND status = 'RESERVED' ORDER BY 1", String.class,
						held.packId()));
	}

	/** Holds locks on every serial of a template from another connection while the action runs. */
	private void whileSerialsAreLocked(UUID templateId, Runnable action) throws Exception {
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch done = new CountDownLatch(1);
		CompletableFuture<Void> other = CompletableFuture.runAsync(() -> tx.executeWithoutResult(status -> {
			jdbc.queryForList("SELECT serial FROM edition_serial WHERE template_id = ? FOR UPDATE", templateId);
			locked.countDown();
			await(done);
		}));
		await(locked);
		try {
			action.run();
		}
		finally {
			done.countDown();
			other.get(30, TimeUnit.SECONDS);
		}
	}

	private static void await(CountDownLatch latch) {
		try {
			assertThat(latch.await(30, TimeUnit.SECONDS)).isTrue();
		}
		catch (InterruptedException ex) {
			throw new IllegalStateException(ex);
		}
	}

	@Test
	void aSlotThatCannotBeReservedLeavesNothingBehind() throws Exception {
		UUID first = template(1);
		UUID second = template(1);
		UUID definition = pack(new Slot(1, first), new Slot(1, second));
		UUID buyer = buyer();

		whileSerialsAreLocked(second, () -> assertThatThrownBy(() -> hold(buyer, definition))
				.isInstanceOf(PackSoldOutException.class));

		assertThat(packs()).isZero();
		assertThat(free(first)).isEqualTo(1);
	}

	@Test
	void anotherTemplateOfThePoolIsTakenWhenOneRunsOut() throws Exception {
		UUID first = template(1);
		UUID second = template(1);
		UUID definition = pack(new Slot(1, first, second));
		boolean skippedTheLocked = false;

		// the draw is random: repeat until it has ranked the locked template first, so the fallback really ran
		for (int round = 0; round < 40 && !skippedTheLocked; round++) {
			UUID buyer = buyer();
			AtomicReference<HoldOrder> held = new AtomicReference<>();
			whileSerialsAreLocked(first, () -> held.set(hold(buyer, definition)));

			assertThat(free(second)).isZero();
			assertThat(free(first)).isEqualTo(1);
			skippedTheLocked = jdbc.queryForObject("SELECT skipped::text FROM pack_draw WHERE pack_id = ?",
					String.class, held.get().packId()).contains(first.toString());
			holds.cancel(held.get().orderId(), buyer);
		}

		assertThat(skippedTheLocked).isTrue();
	}

	@Test
	void aRetireInProgressIsWaitedForAndThenRespected() throws Exception {
		UUID definition = pack(new Slot(1, template(1)));
		UUID buyer = buyer();
		UUID retiredBy = fixtures.user();
		CountDownLatch updated = new CountDownLatch(1);
		CountDownLatch commit = new CountDownLatch(1);
		CompletableFuture<Void> retire = CompletableFuture.runAsync(() -> tx.executeWithoutResult(status -> {
			jdbc.update("UPDATE pack_definition SET status = 'RETIRED', retired_by_user_id = ?, retired_at = now() "
					+ "WHERE pack_definition_id = ?", retiredBy, definition);
			updated.countDown();
			await(commit);
		}));
		await(updated);

		CompletableFuture<HoldOrder> checkout = CompletableFuture.supplyAsync(() -> hold(buyer, definition));
		Thread.sleep(500);
		assertThat(checkout).isNotDone();
		commit.countDown();
		retire.get(30, TimeUnit.SECONDS);

		assertThatThrownBy(() -> checkout.get(30, TimeUnit.SECONDS))
				.hasCauseInstanceOf(PackNotOfferableException.class);
		assertThat(packs()).isZero();
	}

	@Test
	void cancelAndFailGiveTheSerialsBackOnce() {
		UUID template = template(2);
		UUID definition = pack(new Slot(1, template));
		UUID buyer = buyer();
		HoldOrder first = hold(buyer, definition);
		HoldOrder second = hold(buyer, definition);
		assertThatThrownBy(() -> holds.cancel(first.orderId(), buyer())).isInstanceOf(OrderNotFoundException.class);

		assertThat(holds.cancel(first.orderId(), buyer).status()).isEqualTo(OrderStatus.CANCELLED);
		assertThat(holds.cancel(first.orderId(), buyer).status()).isEqualTo(OrderStatus.CANCELLED);
		assertThat(holds.fail(second.orderId()).status()).isEqualTo(OrderStatus.FAILED);
		assertThat(holds.fail(first.orderId()).status()).isEqualTo(OrderStatus.CANCELLED);

		assertThat(free(template)).isEqualTo(2);
	}

	@Test
	void aPaidOrderCannotBeReleased() {
		UUID template = template(1);
		UUID buyer = buyer();
		HoldOrder held = hold(buyer, pack(new Slot(1, template)));
		jdbc.update("UPDATE purchase_order SET status = 'PAID' WHERE order_id = ?", held.orderId());

		assertThatThrownBy(() -> holds.cancel(held.orderId(), buyer)).isInstanceOf(OrderNotCancellableException.class);
		holds.releaseExpired(held.expiresAt().plusSeconds(60));

		assertThat(free(template)).isZero();
		assertThat(packStatus(held.packId())).isEqualTo("HELD");
	}

	@Test
	void aBuyerHoldsAtMostThreePacksAndMustBeEligible() {
		UUID definition = pack(new Slot(1, template(10)));
		UUID buyer = buyer();
		for (int i = 0; i < 3; i++) {
			hold(buyer, definition);
		}
		assertThatThrownBy(() -> hold(buyer, definition)).isInstanceOf(HoldLimitExceededException.class);

		UUID suspended = buyer();
		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED' WHERE collector_id = ?", suspended);
		assertThatThrownBy(() -> hold(suspended, definition)).isInstanceOf(BuyerNotEligibleException.class);
		assertThatThrownBy(() -> hold(UUID.randomUUID(), definition)).isInstanceOf(BuyerNotEligibleException.class);
	}

	@Test
	void anExpiredHoldCountsUntilItIsSwept() {
		UUID definition = pack(new Slot(1, template(10)));
		UUID buyer = buyer();
		for (int i = 0; i < 3; i++) {
			hold(buyer, definition);
		}
		jdbc.update("UPDATE purchase_order SET expires_at = now() - interval '1 minute' WHERE buyer_collector_id = ?",
				buyer);

		assertThatThrownBy(() -> hold(buyer, definition)).isInstanceOf(HoldLimitExceededException.class);
		holds.releaseExpired(Instant.now());

		assertThat(hold(buyer, definition).status()).isEqualTo(OrderStatus.HELD);
	}

	@Test
	void holdingAndGivingUpIsLimitedToTenADay() {
		UUID definition = pack(new Slot(1, template(20)));
		UUID buyer = buyer();
		HoldOrder paid = hold(buyer, definition);
		jdbc.update("UPDATE purchase_order SET status = 'PAID' WHERE order_id = ?", paid.orderId());
		for (int i = 0; i < 10; i++) {
			holds.cancel(hold(buyer, definition).orderId(), buyer);
		}

		assertThatThrownBy(() -> hold(buyer, definition)).isInstanceOf(HoldRateLimitExceededException.class);

		jdbc.update("UPDATE purchase_order SET created_at = now() - interval '25 hours' WHERE buyer_collector_id = ?",
				buyer);
		assertThat(hold(buyer, definition).status()).isEqualTo(OrderStatus.HELD);
	}

	@Test
	void aCounterEditionDoesNotGetItsNumberBack() {
		UUID counted = template(0);
		editions.provisionCounter(counted, 1L);
		UUID definition = pack(new Slot(1, counted));
		UUID buyer = buyer();
		HoldOrder held = hold(buyer, definition);

		holds.cancel(held.orderId(), buyer);

		assertThat(offers.evaluate(definition)).isEqualTo(PackOfferabilityService.Offerability.SOLD_OUT);
	}
}
