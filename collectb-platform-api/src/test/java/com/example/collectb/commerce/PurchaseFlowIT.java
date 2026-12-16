package com.example.collectb.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.service.EditionAllocationService;
import com.example.collectb.adc.service.VaultQueryService;
import com.example.collectb.commerce.mock.MockPaymentProvider;
import com.example.collectb.commerce.mock.MockScenario;
import com.example.collectb.commerce.model.AttemptStatus;
import com.example.collectb.commerce.model.OrderStatus;
import com.example.collectb.commerce.model.PaymentEventType;
import com.example.collectb.commerce.service.AuthorizeCommand;
import com.example.collectb.commerce.service.CheckoutHoldService;
import com.example.collectb.commerce.service.HoldOrder;
import com.example.collectb.commerce.service.OrderNotCancellableException;
import com.example.collectb.commerce.service.OrderNotFoundException;
import com.example.collectb.commerce.service.OrderNotPayableException;
import com.example.collectb.commerce.service.PackInventoryPort;
import com.example.collectb.commerce.service.PaymentEventService;
import com.example.collectb.commerce.service.PaymentPort;
import com.example.collectb.commerce.service.PurchaseNotAllowedException;
import com.example.collectb.commerce.service.PurchaseService;
import com.example.collectb.commerce.service.RawProviderEvent;
import com.example.collectb.pack.PackFixtures;
import com.example.collectb.pack.PackFixtures.Slot;
import com.example.collectb.pack.PackRecordForger;

/** PK-31: a paid pack is filled exactly once, survives crashes, and an unpaid one gives everything back. */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false",
		"collectb.commerce.purchase.recovery-enabled=false", "collectb.commerce.reconciliation.enabled=false", "collectb.pack-mint.enabled=false" })
@Import(PostgresTestcontainerConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class PurchaseFlowIT {

	private static final int CARDS = 3;

	@Autowired
	private PurchaseService purchases;
	@Autowired
	private CheckoutHoldService holds;
	@Autowired
	private PaymentEventService paymentEvents;
	@Autowired
	private EditionAllocationService editions;
	@Autowired
	private VaultQueryService vault;
	@Autowired
	private JdbcTemplate jdbc;
	@MockitoSpyBean
	private MockPaymentProvider provider;
	@MockitoSpyBean
	private PackInventoryPort inventory;

	private PackFixtures fixtures;
	private UUID brandId;
	private UUID buyer;
	private UUID definition;
	private List<UUID> templates;

	@BeforeEach
	void setUp() {
		// delayed reports of an earlier test point at rows that are gone
		provider.release();
		provider.drainEvents();
		fixtures = new PackFixtures(jdbc, editions);
		brandId = fixtures.brand();
		UUID collectionId = fixtures.collection(brandId, "PUBLISHED");
		terms();
		buyer = UUID.randomUUID();
		jdbc.update("INSERT INTO collector (collector_id, user_id, display_name, birth_date, age_confirmed_at, country, region) VALUES (?, ?, 'Buyer', DATE '1990-01-01', now(), 'US', 'NY')", buyer,
				fixtures.user());
		templates = IntStream.range(0, CARDS)
				.mapToObj(i -> fixtures.template(collectionId, "PUBLISHED", 5)).toList();
		definition = fixtures.pack(brandId, collectionId, "PUBLISHED", null, null,
				new Slot(2, templates.get(0), templates.get(1)), new Slot(1, templates.get(2)));
	}

	@AfterEach
	void cleanUp() {
		String packs = "(SELECT pack_id FROM pack WHERE brand_id = '" + brandId + "')";
		String adcs = "(SELECT adc_id FROM adc WHERE brand_id = '" + brandId + "')";
		String sales = "(SELECT transaction_id FROM transaction WHERE brand_id = '" + brandId + "')";
		jdbc.update("DELETE FROM outbox_event WHERE aggregate_id IN " + packs);
		PackRecordForger.run(jdbc, "DELETE FROM pack_adc WHERE pack_id IN " + packs);
		jdbc.update("DELETE FROM ownership_record WHERE adc_id IN " + adcs);
		templates.forEach(t -> jdbc.update("DELETE FROM edition_serial WHERE template_id = ?", t));
		jdbc.update("DELETE FROM adc WHERE brand_id = ?", brandId);
		PackRecordForger.run(jdbc, "DELETE FROM system_refund WHERE order_id IN "
				+ "(SELECT order_id FROM purchase_order WHERE brand_id = '" + brandId + "')");
		PackRecordForger.run(jdbc,
				"DELETE FROM brand_payout_batch_item WHERE batch_id IN (SELECT batch_id FROM brand_payout_batch "
						+ "WHERE brand_id = '" + brandId + "')",
				"DELETE FROM brand_payout_batch WHERE brand_id = '" + brandId + "'",
				"DELETE FROM brand_payout_accrual WHERE brand_id = '" + brandId + "'");
		jdbc.update("DELETE FROM purchase_order WHERE brand_id = ?", brandId);
		jdbc.update("DELETE FROM payment_webhook_event WHERE attempt_id IN "
				+ "(SELECT attempt_id FROM payment_attempt WHERE transaction_id IN " + sales + ")");
		jdbc.update("DELETE FROM payment_attempt WHERE transaction_id IN " + sales);
		jdbc.update("DELETE FROM settlement_record WHERE transaction_id IN " + sales);
		jdbc.update("DELETE FROM transaction WHERE brand_id = ?", brandId);
		jdbc.update("DELETE FROM brand_commercial_terms WHERE brand_id = ?", brandId);
		fixtures.cleanUp();
		jdbc.update("DELETE FROM collector WHERE collector_id = ?", buyer);
	}

	@ParameterizedTest
	@EnumSource(value = MockScenario.class, names = { "SUCCESS", "DUPLICATE" })
	void aConfirmedPaymentFillsThePackExactlyOnce(MockScenario scenario) {
		script(scenario);
		HoldOrder order = hold();

		purchases.pay(order.orderId(), buyer);
		List<RawProviderEvent> delivered = pump();

		assertFilledOnce(order);
		// late and reordered redelivery of everything changes nothing
		delivered.reversed().forEach(purchases::onProviderEvent);
		purchases.recover();
		assertFilledOnce(order);
	}

	@Test
	void concurrentDeliveriesAndRecoveryFillOnce() throws Exception {
		script(MockScenario.DELAYED);
		HoldOrder order = hold();
		purchases.pay(order.orderId(), buyer);
		provider.release();
		pump();
		provider.release();
		List<RawProviderEvent> captured = provider.drainEvents();
		assertThat(captured).hasSize(1);

		ExecutorService pool = Executors.newFixedThreadPool(6);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<?>> calls = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			boolean event = i % 2 == 0;
			calls.add(pool.submit(() -> {
				start.await();
				if (event) {
					purchases.onProviderEvent(captured.getFirst());
				}
				else {
					purchases.recover();
				}
				return null;
			}));
		}
		start.countDown();
		for (Future<?> call : calls) {
			call.get(60, TimeUnit.SECONDS);
		}
		pool.shutdown();

		assertFilledOnce(order);
	}

	@Test
	void aCrashBetweenPaymentAndFillIsResumed() {
		doAnswer(invocation -> {
			invocation.callRealMethod();
			throw new IllegalStateException("crash after the fill, before the commit");
		}).when(inventory).fill(any(), any(), any());
		HoldOrder order = hold();

		purchases.pay(order.orderId(), buyer);
		pump();

		assertThat(status(order)).isEqualTo(OrderStatus.PAID);
		assertThat(adcCount()).isZero();
		assertThat(events(order)).isEmpty();
		assertThat(fillAttempts(order)).isOne();

		reset(inventory);
		purchases.recover();

		assertFilledOnce(order);
	}

	@Test
	void aCrashBeforeTheCaptureCallIsResumedAndTheHoldSurvivesMeanwhile() {
		doThrow(new IllegalStateException("provider unreachable")).when(provider).capture(any());
		HoldOrder order = hold();
		purchases.pay(order.orderId(), buyer);
		pump();

		assertThat(status(order)).isEqualTo(OrderStatus.PAYMENT_PENDING);
		expire(order);
		holds.releaseExpired(Instant.now());
		assertThat(status(order)).isEqualTo(OrderStatus.PAYMENT_PENDING);
		assertThatThrownBy(() -> holds.cancel(order.orderId(), buyer))
				.isInstanceOf(OrderNotCancellableException.class);
		assertThat(packStatus(order)).isEqualTo("HELD");

		reset(provider);
		purchases.recover();
		pump();

		assertFilledOnce(order);
	}

	@Test
	void aFailedPaymentReleasesTheHoldAndCreatesNothing() {
		script(MockScenario.FAILURE);
		HoldOrder order = hold();

		purchases.pay(order.orderId(), buyer);
		pump();

		assertNothingSold(order, OrderStatus.FAILED);
		assertThatThrownBy(() -> purchases.pay(order.orderId(), buyer)).isInstanceOf(OrderNotPayableException.class);
	}

	@Test
	void theMintIsRequestedOnlyAfterThePaymentIsConfirmed() {
		script(MockScenario.DELAYED);
		HoldOrder order = hold();

		purchases.pay(order.orderId(), buyer);
		assertThat(events(order)).isEmpty();
		provider.release();
		pump();
		// authorized and capture asked for, but not confirmed
		purchases.recover();
		assertThat(events(order)).isEmpty();
		assertThat(adcCount()).isZero();

		provider.release();
		pump();

		assertThat(events(order)).containsExactlyInAnyOrder("pack.mint-requested", "pack.purchase-confirmed");
		assertThat(payloadKeys("pack.mint-requested")).containsExactlyInAnyOrder("orderId", "packId");
		assertThat(payloadKeys("pack.purchase-confirmed")).containsExactlyInAnyOrder("orderId", "packId", "brandId",
				"packDefinitionId");
	}

	@Test
	void aReportedCaptureThatTheProviderDoesNotConfirmIsNeverFilled() {
		script(MockScenario.DELAYED);
		HoldOrder order = hold();
		purchases.pay(order.orderId(), buyer);
		UUID attempt = attemptId(order);

		purchases.onProviderEvent(provider.forge("forged", attempt, PaymentEventType.CAPTURED, 499, "USD"));
		IntStream.range(0, 6).forEach(i -> purchases.recover());

		assertThat(status(order)).isEqualTo(OrderStatus.PAID);
		assertThat(adcCount()).isZero();
		assertThat(blockedReason(order)).isNull();
		assertThat(fillAttempts(order)).isGreaterThanOrEqualTo(6);
	}

	@Test
	void anAuthorizationForAHoldThatRanOutIsVoidedAndNeverCaptured() {
		script(MockScenario.DELAYED);
		HoldOrder order = hold();
		purchases.pay(order.orderId(), buyer);
		expire(order);

		provider.release();
		pump();
		provider.release();
		pump();

		verify(provider, never()).capture(any());
		assertNothingSold(order, OrderStatus.EXPIRED);
		assertThat(attemptStatus(order)).isEqualTo("VOIDED");
	}

	@Test
	void anAuthorizationArrivingAfterTheSweeperIsVoided() {
		script(MockScenario.DELAYED);
		HoldOrder order = hold();
		purchases.pay(order.orderId(), buyer);
		expire(order);
		holds.releaseExpired(Instant.now());
		assertThat(status(order)).isEqualTo(OrderStatus.EXPIRED);

		provider.release();
		pump();
		provider.release();
		pump();

		verify(provider, never()).capture(any());
		assertNothingSold(order, OrderStatus.EXPIRED);
		assertThat(attemptStatus(order)).isEqualTo("VOIDED");
	}

	@ParameterizedTest
	@ValueSource(strings = { "UPDATE brand SET license_status = 'SUSPENDED' WHERE brand_id = ?",
			"UPDATE collector SET account_status = 'SUSPENDED' WHERE collector_id = ?",
			"UPDATE collectible_template SET publish_status = 'RETIRED' WHERE template_id = ?",
			"UPDATE collection SET release_start_at = now() + interval '1 day' WHERE brand_id = ?" })
	void whatChangedSinceTheHoldStopsTheCapture(String change) {
		script(MockScenario.DELAYED);
		HoldOrder order = hold();
		purchases.pay(order.orderId(), buyer);

		jdbc.update(change, change.contains("collector_id") ? buyer
				: change.contains("template_id") ? templates.get(2) : brandId);
		provider.release();
		pump();
		provider.release();
		pump();

		verify(provider, never()).capture(any());
		assertNothingSold(order, OrderStatus.FAILED);
	}

	@Test
	void aPaidPackIsFilledEvenIfTheBrandIsSuspendedAfterCapture() {
		script(MockScenario.DELAYED);
		HoldOrder order = hold();
		purchases.pay(order.orderId(), buyer);
		provider.release();
		pump();

		jdbc.update("UPDATE brand SET license_status = 'SUSPENDED' WHERE brand_id = ?", brandId);
		provider.release();
		pump();

		assertFilledOnce(order);
	}

	@Test
	void aTamperedDrawIsNeverFilled() {
		script(MockScenario.DELAYED);
		HoldOrder order = hold();
		purchases.pay(order.orderId(), buyer);
		provider.release();
		pump();

		PackRecordForger.run(jdbc,
				"UPDATE pack_slot_item SET serial = serial + 100 WHERE pack_id = '" + order.packId() + "'");
		provider.release();
		pump();
		purchases.recover();

		// neither filled nor refunded: a failed check waits for a person
		assertThat(status(order)).isEqualTo(OrderStatus.PAID);
		assertThat(packStatus(order)).isEqualTo("HELD");
		assertThat(attemptStatus(order)).isEqualTo("CAPTURED");
		assertThat(adcCount()).isZero();
		assertThat(events(order)).isEmpty();
		assertThat(blockedReason(order)).isNotNull();
	}

	@Test
	void aPackWhoseKeyIsMissingIsFilledOnceTheKeyIsBack() {
		script(MockScenario.DELAYED);
		HoldOrder order = hold();
		purchases.pay(order.orderId(), buyer);
		provider.release();
		pump();
		String where = " WHERE pack_id = '" + order.packId() + "'";
		String key = jdbc.queryForObject("SELECT mac_key_id FROM pack_draw" + where, String.class);

		PackRecordForger.run(jdbc, "UPDATE pack_draw SET mac_key_id = 'other'" + where);
		provider.release();
		pump();
		IntStream.range(0, 7).forEach(i -> purchases.recover());

		assertThat(blockedReason(order)).isNull();
		assertThat(fillAttempts(order)).isGreaterThanOrEqualTo(7);
		assertThat(adcCount()).isZero();

		PackRecordForger.run(jdbc, "UPDATE pack_draw SET mac_key_id = '" + key + "'" + where);
		purchases.recover();

		assertFilledOnce(order);
	}

	@Test
	void aLostCaptureReportIsAskedForAndTheOrderFinishes() {
		HoldOrder order = hold();
		purchases.pay(order.orderId(), buyer);
		provider.drainEvents().forEach(purchases::onProviderEvent);
		// the confirmation of the capture never arrives
		assertThat(provider.drainEvents()).hasSize(1);
		assertThat(status(order)).isEqualTo(OrderStatus.PAYMENT_PENDING);

		purchases.recover();

		assertFilledOnce(order);
	}

	@ParameterizedTest
	@EnumSource(value = PaymentEventType.class, names = { "FAILED", "REFUNDED" })
	void aCaptureThatEndsWithoutMoneyReleasesTheHold(PaymentEventType outcome) {
		script(MockScenario.DELAYED);
		HoldOrder order = hold();
		purchases.pay(order.orderId(), buyer);
		provider.release();
		pump();

		purchases.onProviderEvent(provider.forge("ended", attemptId(order), outcome, 499, "USD"));

		assertNothingSold(order, OrderStatus.FAILED);
	}

	@Test
	void payingAgainAfterTheHoldRanOutDoesNotAskTheProvider() {
		doThrow(new IllegalStateException("provider unreachable")).when(provider).authorize(any());
		HoldOrder order = hold();
		assertThatThrownBy(() -> purchases.pay(order.orderId(), buyer)).isInstanceOf(IllegalStateException.class);
		expire(order);

		assertThatThrownBy(() -> purchases.pay(order.orderId(), buyer)).isInstanceOf(OrderNotPayableException.class);

		verify(provider, times(1)).authorize(any());
	}

	@Test
	void aRefundThatArrivesBeforeTheFillStopsIt() {
		doThrow(new IllegalStateException("crash")).when(inventory).fill(any(), any(), any());
		HoldOrder order = hold();
		purchases.pay(order.orderId(), buyer);
		pump();
		reset(inventory);
		// the refund is recorded while the provider's own answer, which lags behind, is being fetched
		doAnswer(invocation -> {
			paymentEvents.handle(provider.forge("refund", attemptId(order), PaymentEventType.REFUNDED, 499, "USD"));
			return Optional.of(new PaymentPort.PaymentState(AttemptStatus.CAPTURED, order.orderId(), 499, "USD"));
		}).when(provider).lookup(any());
		purchases.recover();

		assertThat(adcCount()).isZero();
		assertThat(blockedReason(order)).isEqualTo("PAYMENT_NOT_CAPTURED");
		reset(provider);
		purchases.recover();
		assertThat(status(order)).isEqualTo(OrderStatus.REFUNDED);
		assertThat(packStatus(order)).isEqualTo("RELEASED");
	}

	@Test
	void aFailedWriteDoesNotPutSealedContentsInTheLogs(CapturedOutput output) {
		script(MockScenario.DELAYED);
		HoldOrder order = hold();
		purchases.pay(order.orderId(), buyer);
		provider.release();
		pump();
		// an ADC that already has one of the held serials makes the fill's insert fail
		var held = jdbc.queryForMap("SELECT template_id, serial FROM pack_slot_item WHERE pack_id = ? LIMIT 1",
				order.packId());
		jdbc.update("INSERT INTO adc (adc_id, template_id, brand_id, initial_collector_id, serial) VALUES (?, ?, ?, ?, ?)",
				UUID.randomUUID(), held.get("template_id"), brandId, buyer, held.get("serial"));
		int before = output.getAll().length();

		provider.release();
		pump();

		assertThat(status(order)).isEqualTo(OrderStatus.PAID);
		assertThat(fillAttempts(order)).isOne();
		assertThat(output.getAll().substring(before)).contains("Could not fill")
				.doesNotContain(held.get("template_id").toString()).doesNotContain("Key (");
	}

	@Test
	void onlyTheBuyerPaysAndPayingTwiceOpensOneSale() {
		script(MockScenario.DELAYED);
		HoldOrder order = hold();

		assertThatThrownBy(() -> purchases.pay(order.orderId(), UUID.randomUUID()))
				.isInstanceOf(OrderNotFoundException.class);
		purchases.pay(order.orderId(), buyer);
		purchases.pay(order.orderId(), buyer);

		assertThat(jdbc.queryForObject("SELECT count(*) FROM transaction WHERE brand_id = ?", Integer.class, brandId))
				.isOne();
	}

	@Test
	void aBrandWithoutTermsCannotBePaid() {
		jdbc.update("DELETE FROM brand_commercial_terms WHERE brand_id = ?", brandId);
		HoldOrder order = hold();

		assertThatThrownBy(() -> purchases.pay(order.orderId(), buyer))
				.isInstanceOf(PurchaseNotAllowedException.class);
		assertThat(status(order)).isEqualTo(OrderStatus.HELD);
	}

	private void assertFilledOnce(HoldOrder order) {
		assertThat(status(order)).isEqualTo(OrderStatus.FULFILLED);
		assertThat(packStatus(order)).isEqualTo("SEALED");
		assertThat(adcCount()).isEqualTo(CARDS);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM pack_adc WHERE pack_id = ?", Integer.class,
				order.packId())).isEqualTo(CARDS);
		assertThat(jdbc.queryForObject("""
				SELECT count(*) FROM ownership_record o JOIN adc a ON a.adc_id = o.adc_id
				WHERE a.brand_id = ? AND o.collector_id = ? AND o.valid_to IS NULL
				""", Integer.class, brandId, buyer)).isEqualTo(CARDS);
		// each ADC carries the template and serial that were drawn
		assertThat(jdbc.queryForObject("""
				SELECT count(*) FROM pack_adc p
				JOIN pack_slot_item i ON i.pack_id = p.pack_id AND i.position = p.position
				JOIN adc a ON a.adc_id = p.adc_id AND a.template_id = i.template_id AND a.serial = i.serial
				JOIN edition_serial s ON s.adc_id = a.adc_id AND s.pack_id = p.pack_id
				WHERE p.pack_id = ?
				""", Integer.class, order.packId())).isEqualTo(CARDS);
		assertThat(events(order)).containsExactlyInAnyOrder("pack.mint-requested", "pack.purchase-confirmed");
		// still sealed: the buyer's vault must not reveal it
		assertThat(vault.holdings(buyer, 0, 20).getTotalElements()).isZero();
		assertThat(vault.holdings(buyer, 0, 20).getContent()).isEmpty();
	}

	private void assertNothingSold(HoldOrder order, OrderStatus expected) {
		assertThat(status(order)).isEqualTo(expected);
		assertThat(packStatus(order)).isEqualTo("RELEASED");
		assertThat(adcCount()).isZero();
		assertThat(events(order)).isEmpty();
		templates.forEach(t -> assertThat(jdbc.queryForObject(
				"SELECT count(*) FROM edition_serial WHERE template_id = ? AND status = 'FREE'", Integer.class, t))
				.isEqualTo(5));
	}

	/** Makes the mock behave this way for whatever attempt is authorized next. */
	private void script(MockScenario scenario) {
		doAnswer(invocation -> {
			AuthorizeCommand command = invocation.getArgument(0);
			provider.script(command.attemptId(), scenario);
			return invocation.callRealMethod();
		}).when(provider).authorize(any());
	}

	/** Delivers every queued event, including those the delivery causes. */
	private List<RawProviderEvent> pump() {
		List<RawProviderEvent> delivered = new ArrayList<>();
		for (List<RawProviderEvent> batch = provider.drainEvents(); !batch.isEmpty(); batch = provider.drainEvents()) {
			batch.forEach(purchases::onProviderEvent);
			delivered.addAll(batch);
		}
		return delivered;
	}

	private void terms() {
		jdbc.update("""
				INSERT INTO brand_commercial_terms (terms_id, brand_id, effective_from, hold_minutes, platform_fee_bps,
					payout_schedule, payout_currency, minimum_payout_minor, reserve_days, created_by_user_id, created_at)
				VALUES (?, ?, now() - interval '1 day', 25, 750, 'MONTHLY', 'USD', 1000, 14, ?, now())
				""", UUID.randomUUID(), brandId, fixtures.user());
	}

	private HoldOrder hold() {
		return holds.hold(buyer, definition, UUID.randomUUID().toString()).order();
	}

	private void expire(HoldOrder order) {
		jdbc.update("UPDATE purchase_order SET expires_at = now() - interval '1 minute' WHERE order_id = ?",
				order.orderId());
	}

	private OrderStatus status(HoldOrder order) {
		return OrderStatus.valueOf(jdbc.queryForObject("SELECT status FROM purchase_order WHERE order_id = ?",
				String.class, order.orderId()));
	}

	private String packStatus(HoldOrder order) {
		return jdbc.queryForObject("SELECT pack_status FROM pack WHERE pack_id = ?", String.class, order.packId());
	}

	private String blockedReason(HoldOrder order) {
		return jdbc.queryForObject("SELECT fill_blocked_reason FROM purchase_order WHERE order_id = ?", String.class,
				order.orderId());
	}

	private int fillAttempts(HoldOrder order) {
		return jdbc.queryForObject("SELECT fill_attempts FROM purchase_order WHERE order_id = ?", Integer.class,
				order.orderId());
	}

	private int adcCount() {
		return jdbc.queryForObject("SELECT count(*) FROM adc WHERE brand_id = ?", Integer.class, brandId);
	}

	private List<String> events(HoldOrder order) {
		return jdbc.queryForList("SELECT event_type FROM outbox_event WHERE aggregate_id = ?", String.class,
				order.packId());
	}

	private List<String> payloadKeys(String eventType) {
		return jdbc.queryForList("""
				SELECT jsonb_object_keys(e.payload) FROM outbox_event e JOIN pack p ON p.pack_id = e.aggregate_id
				WHERE p.brand_id = ? AND e.event_type = ?
				""", String.class, brandId, eventType);
	}

	private UUID attemptId(HoldOrder order) {
		return jdbc.queryForObject("""
				SELECT a.attempt_id FROM payment_attempt a JOIN purchase_order o ON o.transaction_id = a.transaction_id
				WHERE o.order_id = ?
				""", UUID.class, order.orderId());
	}

	private String attemptStatus(HoldOrder order) {
		return jdbc.queryForObject("""
				SELECT a.status FROM payment_attempt a JOIN purchase_order o ON o.transaction_id = a.transaction_id
				WHERE o.order_id = ?
				""", String.class, order.orderId());
	}
}
