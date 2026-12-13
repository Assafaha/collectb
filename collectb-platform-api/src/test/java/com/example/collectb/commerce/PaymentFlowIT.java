package com.example.collectb.commerce;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.commerce.mock.MockPaymentProvider;
import com.example.collectb.commerce.mock.MockScenario;
import com.example.collectb.commerce.model.EventOutcome;
import com.example.collectb.commerce.model.PaymentEventType;
import com.example.collectb.commerce.service.AuthorizeCommand;
import com.example.collectb.commerce.service.InvalidProviderEventException;
import com.example.collectb.commerce.service.NewSale;
import com.example.collectb.commerce.service.OpenedSale;
import com.example.collectb.commerce.service.PaymentEventService;
import com.example.collectb.commerce.service.PaymentLedgerService;
import com.example.collectb.commerce.service.PaymentOperation;
import com.example.collectb.commerce.service.PaymentSubmission;
import com.example.collectb.commerce.service.RawProviderEvent;
import com.example.collectb.commerce.service.UnknownPaymentException;

/** PK-30: payment records and provider events, driven by the mock provider's scenarios. */
@SpringBootTest
@Import(PostgresTestcontainerConfiguration.class)
class PaymentFlowIT {

	@Autowired
	private PaymentLedgerService ledger;

	@Autowired
	private PaymentEventService events;

	@Autowired
	private MockPaymentProvider provider;

	@Autowired
	private JdbcTemplate jdbc;

	private UUID collectorId;
	private UUID brandId;
	private UUID packId;
	private UUID termsId;

	@BeforeEach
	void setUp() {
		provider.drainEvents();
		UUID userId = jdbc.queryForObject("select user_id from platform_user limit 1", UUID.class);
		collectorId = jdbc.queryForObject("select collector_id from collector limit 1", UUID.class);
		brandId = UUID.randomUUID();
		jdbc.update("""
				insert into brand (brand_id, brand_code, name, license_status, created_by_user_id)
				values (?, ?, ?, 'ACTIVE', ?)
				""", brandId, "pay-" + brandId, "pay " + brandId, userId);
		packId = UUID.randomUUID();
		UUID collectionId = UUID.randomUUID();
		jdbc.update("""
				insert into collection (collection_id, brand_id, collection_code, name, release_status,
						created_by_user_id)
				values (?, ?, ?, 'Payment test', 'PUBLISHED', ?)
				""", collectionId, brandId, "pay-" + collectionId, userId);
		jdbc.update("""
				insert into pack_definition (pack_definition_id, brand_id, collection_id, card_count, name, price_minor,
						currency, created_by_user_id, updated_by_user_id)
				values (?, ?, ?, 1, 'Pack', 999, 'USD', ?, ?)
				""", packId, brandId, collectionId, userId, userId);
		termsId = UUID.randomUUID();
		jdbc.update("""
				insert into brand_commercial_terms (terms_id, brand_id, effective_from, hold_minutes, platform_fee_bps,
						payout_schedule, payout_currency, minimum_payout_minor, reserve_days, created_by_user_id,
						created_at)
				values (?, ?, now(), 10, 1500, 'MONTHLY', 'USD', 0, 14, ?, now())
				""", termsId, brandId, userId);
	}

	@AfterEach
	void cleanUp() {
		String mine = "(select transaction_id from transaction where brand_id = ?)";
		jdbc.update("delete from payment_webhook_event where attempt_id in "
				+ "(select attempt_id from payment_attempt where transaction_id in " + mine + ")", brandId);
		jdbc.update("delete from payment_attempt where transaction_id in " + mine, brandId);
		jdbc.update("delete from settlement_record where transaction_id in " + mine, brandId);
		jdbc.update("delete from transaction where brand_id = ?", brandId);
		jdbc.update("delete from pack_definition where brand_id = ?", brandId);
		jdbc.update("delete from collection where brand_id = ?", brandId);
		jdbc.update("delete from brand_commercial_terms where brand_id = ?", brandId);
		jdbc.update("delete from brand where brand_id = ?", brandId);
	}

	private OpenedSale open() {
		return ledger.open(new NewSale(collectorId, brandId, packId, termsId, 999, "USD", 1500), "mock");
	}

	private PaymentSubmission authorize(OpenedSale sale) {
		PaymentSubmission submission = provider.authorize(new AuthorizeCommand(sale.attemptId(), UUID.randomUUID(), sale.amountMinor(),
				sale.currency(), sale.attemptId() + ":authorize"));
		ledger.markSubmitted(sale.attemptId(), submission.providerRef());
		return submission;
	}

	private PaymentOperation operation(OpenedSale sale, String name) {
		return new PaymentOperation(sale.attemptId(), "mock_" + sale.attemptId(), sale.amountMinor(), sale.currency(),
				sale.attemptId() + ":" + name);
	}

	private List<EventOutcome> deliver() {
		List<EventOutcome> outcomes = new ArrayList<>();
		for (RawProviderEvent event : provider.drainEvents()) {
			outcomes.add(events.handle(event).outcome());
		}
		return outcomes;
	}

	private EventOutcome report(OpenedSale sale, PaymentEventType type) {
		return events.handle(provider.forge(UUID.randomUUID().toString(), sale.attemptId(), type, sale.amountMinor(),
				sale.currency())).outcome();
	}

	private String transactionStatus(OpenedSale sale) {
		return jdbc.queryForObject("select status from transaction where transaction_id = ?", String.class,
				sale.transactionId());
	}

	private String attemptStatus(OpenedSale sale) {
		return jdbc.queryForObject("select status from payment_attempt where attempt_id = ?", String.class,
				sale.attemptId());
	}

	private List<Map<String, Object>> settlements(OpenedSale sale) {
		return jdbc.queryForList("select * from settlement_record where transaction_id = ?", sale.transactionId());
	}

	@Test
	void theIntentIsRecordedWithSellerAndPriceBeforeAnyProviderCall() {
		OpenedSale sale = open();

		Map<String, Object> row = jdbc.queryForMap("select * from transaction where transaction_id = ?",
				sale.transactionId());
		assertThat(row).containsEntry("status", "CREATED").containsEntry("seller_of_record", "COLLECTB_PLATFORM")
				.containsEntry("price_minor", 999L).containsEntry("platform_fee_bps", 1500);
		assertThat(row.get("tax_amount_minor")).isNull();
		assertThat(attemptStatus(sale)).isEqualTo("CREATED");
		assertThat(provider.drainEvents()).isEmpty();
	}

	@Test
	void aSuccessfulPaymentSettlesWithTheFeeRoundedDown() {
		OpenedSale sale = open();
		authorize(sale);
		assertThat(transactionStatus(sale)).isEqualTo("PAYMENT_PENDING");
		assertThat(deliver()).containsExactly(EventOutcome.APPLIED);
		provider.capture(operation(sale, "capture"));
		assertThat(deliver()).containsExactly(EventOutcome.APPLIED);

		assertThat(transactionStatus(sale)).isEqualTo("SETTLED");
		assertThat(attemptStatus(sale)).isEqualTo("CAPTURED");
		assertThat(settlements(sale)).singleElement().satisfies(row -> assertThat(row)
				.containsEntry("gross_amount_minor", 999L).containsEntry("fee_amount_minor", 149L)
				.containsEntry("net_amount_minor", 850L).containsEntry("payment_status", "SETTLED"));
	}

	@Test
	void aRefusedPaymentFailsTheSaleWithoutASettlement() {
		OpenedSale sale = open();
		provider.script(sale.attemptId(), MockScenario.FAILURE);
		authorize(sale);
		deliver();

		assertThat(transactionStatus(sale)).isEqualTo("FAILED");
		assertThat(settlements(sale)).isEmpty();
	}

	@Test
	void aDelayedConfirmationChangesNothingUntilItArrives() {
		OpenedSale sale = open();
		provider.script(sale.attemptId(), MockScenario.DELAYED);
		authorize(sale);
		assertThat(deliver()).isEmpty();
		assertThat(attemptStatus(sale)).isEqualTo("CREATED");

		provider.release();
		assertThat(deliver()).containsExactly(EventOutcome.APPLIED);
		assertThat(attemptStatus(sale)).isEqualTo("AUTHORIZED");
	}

	@Test
	void aDuplicateConfirmationIsANoOp() {
		OpenedSale sale = open();
		provider.script(sale.attemptId(), MockScenario.DUPLICATE);
		authorize(sale);
		deliver();
		provider.capture(operation(sale, "capture"));
		List<RawProviderEvent> twice = provider.drainEvents();

		assertThat(events.handle(twice.get(0)).outcome()).isEqualTo(EventOutcome.APPLIED);
		Object updatedAt = jdbc.queryForMap("select updated_at from transaction where transaction_id = ?",
				sale.transactionId()).get("updated_at");
		assertThat(events.handle(twice.get(1)).outcome()).isEqualTo(EventOutcome.DUPLICATE);

		assertThat(settlements(sale)).hasSize(1);
		assertThat(jdbc.queryForMap("select updated_at from transaction where transaction_id = ?",
				sale.transactionId()).get("updated_at")).isEqualTo(updatedAt);
	}

	@Test
	void theSameConfirmationDeliveredAtOnceIsAppliedOnce() {
		for (int i = 0; i < 10; i++) {
			OpenedSale sale = open();
			RawProviderEvent capture = provider.forge(UUID.randomUUID().toString(), sale.attemptId(),
					PaymentEventType.CAPTURED, sale.amountMinor(), sale.currency());
			var first = CompletableFuture.supplyAsync(() -> events.handle(capture).outcome());
			var second = CompletableFuture.supplyAsync(() -> events.handle(capture).outcome());

			assertThat(List.of(first.join(), second.join()))
					.containsExactlyInAnyOrder(EventOutcome.APPLIED, EventOutcome.DUPLICATE);
			assertThat(settlements(sale)).hasSize(1);
		}
	}

	@Test
	void anAuthorizationArrivingAfterTheCaptureIsIgnored() {
		OpenedSale sale = open();
		provider.script(sale.attemptId(), MockScenario.OUT_OF_ORDER);
		authorize(sale);
		provider.capture(operation(sale, "capture"));

		assertThat(deliver()).containsExactly(EventOutcome.APPLIED, EventOutcome.IGNORED_STALE);
		assertThat(transactionStatus(sale)).isEqualTo("SETTLED");
		assertThat(attemptStatus(sale)).isEqualTo("CAPTURED");
	}

	@Test
	void aRefundKeepsOneSettlementEvenWhenItOvertakesTheCapture() {
		OpenedSale sale = open();

		assertThat(report(sale, PaymentEventType.REFUNDED)).isEqualTo(EventOutcome.APPLIED);
		assertThat(report(sale, PaymentEventType.CAPTURED)).isEqualTo(EventOutcome.IGNORED_STALE);

		assertThat(attemptStatus(sale)).isEqualTo("REFUNDED");
		assertThat(settlements(sale)).singleElement()
				.satisfies(row -> assertThat(row).containsEntry("payment_status", "REFUNDED"));
	}

	@Test
	void contradictionsAndWrongAmountsAreFlaggedAndChangeNothing() {
		OpenedSale sale = open();
		assertThat(events.handle(provider.forge("short", sale.attemptId(), PaymentEventType.CAPTURED, 1, "USD"))
				.outcome()).isEqualTo(EventOutcome.CONFLICT);
		assertThat(transactionStatus(sale)).isEqualTo("CREATED");

		assertThat(jdbc.queryForMap("select * from payment_webhook_event where provider_event_id = 'short' "
				+ "and attempt_id = ?", sale.attemptId())).containsEntry("amount_minor", 1L)
						.containsEntry("provider_ref", "mock_" + sale.attemptId());

		report(sale, PaymentEventType.FAILED);
		assertThat(report(sale, PaymentEventType.AUTHORIZED)).isEqualTo(EventOutcome.IGNORED_STALE);
		assertThat(report(sale, PaymentEventType.CAPTURED)).isEqualTo(EventOutcome.CONFLICT);
		assertThat(transactionStatus(sale)).isEqualTo("FAILED");
		assertThat(attemptStatus(sale)).isEqualTo("CAPTURED");
		assertThat(settlements(sale)).isEmpty();
		assertThat(report(sale, PaymentEventType.REFUNDED)).isEqualTo(EventOutcome.APPLIED);
		assertThat(attemptStatus(sale)).isEqualTo("REFUNDED");
	}

	@Test
	void aFailureRacingACaptureNeverLosesTheMoney() {
		for (int i = 0; i < 10; i++) {
			OpenedSale sale = open();
			var failed = CompletableFuture.supplyAsync(() -> report(sale, PaymentEventType.FAILED));
			var captured = CompletableFuture.supplyAsync(() -> report(sale, PaymentEventType.CAPTURED));

			assertThat(List.of(failed.join(), captured.join()))
					.containsExactlyInAnyOrder(EventOutcome.APPLIED, EventOutcome.CONFLICT);
			assertThat(attemptStatus(sale)).isEqualTo("CAPTURED");
		}
	}

	@Test
	void aSaleCannotPointAtAnotherBrandsPackOrTerms() {
		UUID otherBrand = jdbc.queryForObject("select brand_id from brand where brand_id <> ? limit 1", UUID.class,
				brandId);

		assertThatThrownBy(() -> ledger
				.open(new NewSale(collectorId, otherBrand, packId, termsId, 999, "USD", 1500), "mock"))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void moneyArrivingForAClosedSaleIsRememberedButNotSettled() {
		OpenedSale sale = open();
		jdbc.update("update transaction set status = 'CANCELLED' where transaction_id = ?", sale.transactionId());

		assertThat(report(sale, PaymentEventType.CAPTURED)).isEqualTo(EventOutcome.CONFLICT);
		assertThat(attemptStatus(sale)).isEqualTo("CAPTURED");
		assertThat(transactionStatus(sale)).isEqualTo("CANCELLED");
		assertThat(settlements(sale)).isEmpty();

		assertThat(report(sale, PaymentEventType.REFUNDED)).isEqualTo(EventOutcome.APPLIED);
		assertThat(attemptStatus(sale)).isEqualTo("REFUNDED");
		assertThat(settlements(sale)).isEmpty();
	}

	@Test
	void forgedOrUnknownEventsStoreNothing() {
		OpenedSale sale = open();
		RawProviderEvent genuine = provider.forge("e", sale.attemptId(), PaymentEventType.CAPTURED, 999, "USD");

		assertThatThrownBy(() -> events.handle(new RawProviderEvent(genuine.body(), "00")))
				.isInstanceOf(InvalidProviderEventException.class);
		assertThatThrownBy(() -> events.handle(
				provider.forge("u", UUID.randomUUID(), PaymentEventType.CAPTURED, 999, "USD")))
				.isInstanceOf(UnknownPaymentException.class);
		assertThat(jdbc.queryForObject("select count(*) from payment_webhook_event where attempt_id = ?",
				Integer.class, sale.attemptId())).isZero();
	}

	@Test
	void theDatabaseRejectsASettlementThatDoesNotAddUp() {
		OpenedSale sale = open();

		assertThatThrownBy(() -> jdbc.update("""
				insert into settlement_record (settlement_id, transaction_id, seller_of_record, provider, provider_ref,
						gross_amount_minor, fee_amount_minor, net_amount_minor, currency, payment_status, created_at,
						updated_at)
				values (?, ?, 's', 'mock', 'r', 100, 10, 91, 'USD', 'SETTLED', now(), now())
				""", UUID.randomUUID(), sale.transactionId())).isInstanceOf(DataIntegrityViolationException.class);
	}
}
