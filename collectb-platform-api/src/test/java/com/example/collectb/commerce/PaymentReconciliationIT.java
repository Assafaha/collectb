package com.example.collectb.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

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
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.service.EditionAllocationService;
import com.example.collectb.commerce.mock.MockPaymentProvider;
import com.example.collectb.commerce.mock.MockScenario;
import com.example.collectb.commerce.model.OrderStatus;
import com.example.collectb.commerce.model.ReconciliationReport;
import com.example.collectb.commerce.service.AuthorizeCommand;
import com.example.collectb.commerce.service.CheckoutHoldService;
import com.example.collectb.commerce.service.HoldOrder;
import com.example.collectb.commerce.service.PaymentOperation;
import com.example.collectb.commerce.service.PaymentReconciliationService;
import com.example.collectb.commerce.service.PurchaseService;
import com.example.collectb.commerce.service.RawProviderEvent;
import com.example.collectb.pack.PackFixtures;
import com.example.collectb.pack.PackFixtures.Slot;
import com.example.collectb.pack.PackRecordForger;

/** PK-36: what a report never said is learned by asking, and money for nothing delivered goes back. */
@SpringBootTest(properties = { "collectb.commerce.hold.sweep-enabled=false",
		"collectb.commerce.purchase.recovery-enabled=false", "collectb.commerce.reconciliation.enabled=false", "collectb.pack-mint.enabled=false" })
@Import(PostgresTestcontainerConfiguration.class)
class PaymentReconciliationIT {

	private static final int CARDS = 3;

	@Autowired
	private PurchaseService purchases;
	@Autowired
	private PaymentReconciliationService reconciliation;
	@Autowired
	private CheckoutHoldService holds;
	@Autowired
	private EditionAllocationService editions;
	@Autowired
	private JdbcTemplate jdbc;
	@MockitoSpyBean
	private MockPaymentProvider provider;

	private PackFixtures fixtures;
	private UUID brandId;
	private UUID buyer;
	private UUID definition;
	private List<UUID> templates;

	@BeforeEach
	void setUp() {
		provider.reset();
		fixtures = new PackFixtures(jdbc, editions);
		brandId = fixtures.brand();
		UUID collectionId = fixtures.collection(brandId, "PUBLISHED");
		jdbc.update("""
				INSERT INTO brand_commercial_terms (terms_id, brand_id, effective_from, hold_minutes, platform_fee_bps,
					payout_schedule, payout_currency, minimum_payout_minor, reserve_days, created_by_user_id, created_at)
				VALUES (?, ?, now() - interval '1 day', 25, 750, 'MONTHLY', 'USD', 1000, 14, ?, now())
				""", UUID.randomUUID(), brandId, fixtures.user());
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

	@Test
	void missedReportsAreFoundAndThePackIsFilledOnce() {
		HoldOrder order = hold();
		purchases.pay(order.orderId(), buyer);
		provider.drainEvents();

		// the authorization: the capture is asked for, and its report is lost too
		assertThat(reconciliation.run().applied()).isOne();
		provider.drainEvents();
		assertThat(reconciliation.run().applied()).isOne();

		assertThat(status(order)).isEqualTo(OrderStatus.FULFILLED);
		assertThat(adcCount()).isEqualTo(CARDS);
		ReconciliationReport again = reconciliation.run();
		assertThat(again.applied()).isZero();
		assertThat(again.needsAttention()).isFalse();
		assertThat(adcCount()).isEqualTo(CARDS);
	}

	@Test
	void aPaymentWhoseAnswerWasLostIsFound() {
		doAnswer(invocation -> {
			invocation.callRealMethod();
			throw new IllegalStateException("the answer never came");
		}).when(provider).authorize(any());
		HoldOrder order = hold();
		try {
			purchases.pay(order.orderId(), buyer);
		}
		catch (IllegalStateException expected) {
			// the sale is open and has no provider reference
		}
		provider.drainEvents();

		reconciliation.run();
		pump();

		assertThat(status(order)).isEqualTo(OrderStatus.FULFILLED);
	}

	@Test
	void aLateAuthorizationIsVoidedAndNeverFills() {
		HoldOrder order = delayedAndExpired();

		provider.release();
		provider.drainEvents();
		reconciliation.run();
		provider.release();
		pump();

		assertNothingDelivered(order, "VOIDED");
	}

	@Test
	void moneyTakenAfterTheHoldEndedIsReturned() {
		HoldOrder order = delayedAndExpired();
		provider.release();
		provider.drainEvents();
		// the provider took the money although nothing asked it to
		provider.capture(new PaymentOperation(attemptId(order), "mock_" + attemptId(order), 499, "USD", "rogue"));
		provider.release();
		provider.drainEvents();

		reconciliation.run();
		provider.release();
		pump();
		purchases.recover();
		provider.release();
		pump();

		assertNothingDelivered(order, "REFUNDED");
		assertThat(systemRefund(order)).isEqualTo("HOLD_ENDED");
	}

	@Test
	void aCaptureReportedForAHoldThatRanOutUnsweptIsNotASale() {
		script(MockScenario.DELAYED);
		HoldOrder order = hold();
		purchases.pay(order.orderId(), buyer);
		expire(order);
		provider.release();
		provider.drainEvents();
		provider.capture(new PaymentOperation(attemptId(order), "mock_" + attemptId(order), 499, "USD", "rogue"));
		provider.release();

		pump();
		reconciliation.run();
		provider.release();
		pump();
		purchases.recover();
		provider.release();
		pump();

		assertNothingDelivered(order, "REFUNDED");
		assertThat(jdbc.queryForObject("SELECT payment_status FROM settlement_record WHERE transaction_id = "
				+ "(SELECT transaction_id FROM purchase_order WHERE order_id = ?)", String.class, order.orderId()))
				.isEqualTo("REFUNDED");
	}

	@Test
	void aPaidOrderThatCanNeverBeFilledIsRefunded() {
		script(MockScenario.DELAYED);
		HoldOrder order = hold();
		purchases.pay(order.orderId(), buyer);
		provider.release();
		pump();
		jdbc.update("UPDATE edition_serial SET status = 'FREE', pack_id = NULL WHERE pack_id = ?", order.packId());
		provider.release();
		pump();
		assertThat(status(order)).isEqualTo(OrderStatus.PAID);

		purchases.recover();
		provider.release();
		pump();

		assertThat(status(order)).isEqualTo(OrderStatus.REFUNDED);
		assertThat(attemptStatus(order)).isEqualTo("REFUNDED");
		assertThat(packStatus(order)).isEqualTo("RELEASED");
		assertThat(adcCount()).isZero();
		assertThat(systemRefund(order)).isEqualTo("SERIAL_NOT_RESERVED");
	}

	@Test
	void aDeliveredSaleTheProviderRefundedKeepsBeingReported() {
		HoldOrder order = hold();
		purchases.pay(order.orderId(), buyer);
		pump();
		provider.refund(new PaymentOperation(attemptId(order), "mock_" + attemptId(order), 499, "USD", "charge-back"));
		provider.drainEvents();

		for (int run = 0; run < 2; run++) {
			ReconciliationReport report = reconciliation.run();
			assertThat(report.stuck()).isOne();
			assertThat(report.needsAttention()).isTrue();
		}
		assertThat(status(order)).isEqualTo(OrderStatus.FULFILLED);
		assertThat(attemptStatus(order)).isEqualTo("REFUNDED");
		assertThat(adcCount()).isEqualTo(CARDS);
	}

	@Test
	void whatIsNotOursIsReportedAndLeftAlone() {
		HoldOrder order = hold();
		script(MockScenario.DELAYED);
		purchases.pay(order.orderId(), buyer);
		provider.release();
		provider.drainEvents();
		UUID stranger = UUID.randomUUID();
		provider.authorize(new AuthorizeCommand(stranger, UUID.randomUUID(), 499, "USD", "stranger"));
		provider.drainEvents();
		// the provider holds another amount for our sale
		jdbc.update("UPDATE payment_attempt SET amount_minor = 500 WHERE attempt_id = ?", attemptId(order));

		ReconciliationReport report = reconciliation.run();

		assertThat(report.orphans()).isOne();
		assertThat(report.mismatches()).isOne();
		assertThat(report.applied()).isZero();
		assertThat(attemptStatus(order)).isEqualTo("CREATED");
		assertThat(provider.lookup("mock_" + stranger).orElseThrow().status().name()).isEqualTo("CREATED");
		assertThat(provider.drainEvents()).isEmpty();
	}

	@Test
	void concurrentRunsRecoveryAndReportsTakeTheMoneyOnce() throws Exception {
		HoldOrder order = hold();
		purchases.pay(order.orderId(), buyer);
		List<RawProviderEvent> authorized = provider.drainEvents();

		ExecutorService pool = Executors.newFixedThreadPool(6);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<?>> calls = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			int kind = i % 3;
			calls.add(pool.submit(() -> {
				start.await();
				if (kind == 0) {
					reconciliation.run();
				}
				else if (kind == 1) {
					purchases.recover();
				}
				else {
					purchases.onProviderEvent(authorized.getFirst());
				}
				return null;
			}));
		}
		start.countDown();
		for (Future<?> call : calls) {
			call.get(60, TimeUnit.SECONDS);
		}
		pool.shutdown();
		pump();
		reconciliation.run();

		assertThat(status(order)).isEqualTo(OrderStatus.FULFILLED);
		assertThat(adcCount()).isEqualTo(CARDS);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM settlement_record WHERE transaction_id = "
				+ "(SELECT transaction_id FROM purchase_order WHERE order_id = ?)", Integer.class, order.orderId()))
				.isOne();
	}

	private String systemRefund(HoldOrder order) {
		return jdbc.queryForObject("SELECT reason FROM system_refund WHERE order_id = ?", String.class, order.orderId());
	}

	/** A sale whose authorization is still on its way when the hold ends. */
	private HoldOrder delayedAndExpired() {
		script(MockScenario.DELAYED);
		HoldOrder order = hold();
		purchases.pay(order.orderId(), buyer);
		expire(order);
		holds.releaseExpired(Instant.now());
		assertThat(status(order)).isEqualTo(OrderStatus.EXPIRED);
		return order;
	}

	private void assertNothingDelivered(HoldOrder order, String money) {
		assertThat(status(order)).isEqualTo(OrderStatus.EXPIRED);
		assertThat(attemptStatus(order)).isEqualTo(money);
		assertThat(packStatus(order)).isEqualTo("RELEASED");
		assertThat(adcCount()).isZero();
	}

	private void script(MockScenario scenario) {
		doAnswer(invocation -> {
			AuthorizeCommand command = invocation.getArgument(0);
			provider.script(command.attemptId(), scenario);
			return invocation.callRealMethod();
		}).when(provider).authorize(any());
	}

	private List<RawProviderEvent> pump() {
		List<RawProviderEvent> delivered = new ArrayList<>();
		for (List<RawProviderEvent> batch = provider.drainEvents(); !batch.isEmpty(); batch = provider.drainEvents()) {
			batch.forEach(purchases::onProviderEvent);
			delivered.addAll(batch);
		}
		return delivered;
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

	private int adcCount() {
		return jdbc.queryForObject("SELECT count(*) FROM adc WHERE brand_id = ?", Integer.class, brandId);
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
