package com.example.collectb.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import com.example.collectb.commerce.mock.MockScenario;
import com.example.collectb.commerce.model.ReconciliationReport;
import com.example.collectb.commerce.service.PaymentReconciliationService;
import com.example.collectb.commerce.model.PaymentEventType;

/**
 * TR-10 and TR-11: a card one collector sells to another is paid for with the mock provider and changes owner; whatever
 * goes wrong, either the buyer has the card or the money is back.
 */
class TradeIT extends MarketScenario {

	/** A bid of bob's that alice answered with a card. */
	private record Sale(UUID bid, UUID answer, UUID card) {
	}

	@Autowired
	private PaymentReconciliationService reconciliation;

	@Test
	void aChosenCardIsPaidForAndChangesOwner() throws Exception {
		Sale sale = agreed(2400);
		String confirmed = text(confirm(bob, sale).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("RESERVED"))
				.andExpect(jsonPath("$.priceMinor").value(2400)));
		assertThat(confirmed).doesNotContain(sale.card().toString(), alice.collectorId().toString(), "Mover", "charge");
		assertThat(text(confirm(bob, sale).andExpect(status().isOk()))).as("a repeat").isEqualTo(confirmed);
		UUID trade = tradeId(sale);

		// promised to this buyer: nobody can take it away now
		withdrawAnswer(alice, sale.answer()).andExpect(status().isConflict())
				.andExpect(content().string("The buyer has chosen this answer."));
		withdraw(bob, sale.bid()).andExpect(status().isConflict());
		as(alice, post(ME + "/adcs/" + sale.card() + "/gift").header("Idempotency-Key", "g")
				.contentType(MediaType.APPLICATION_JSON).content("{\"recipientCode\":\"" + codeOf(carol) + "\"}"))
				.andExpect(status().isConflict());
		as(carol, get(ME + "/trades/" + trade)).andExpect(status().isNotFound());
		pay(carol, trade).andExpect(status().isNotFound());
		as(alice, post(ME + "/trades/" + trade + "/cancel")).andExpect(status().isNotFound());

		pay(bob, trade).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAYMENT_PENDING"));
		pay(bob, trade).andExpect(status().isOk());
		assertThat(holder(sale.card())).as("not before the money is confirmed").isEqualTo(alice.collectorId());
		deliverPayments();
		assertThat(stateOf(trade)).isEqualTo("COMPLETED");
		assertThat(holder(sale.card())).isEqualTo(bob.collectorId());
		mine(bob).andExpect(jsonPath("$.items[0].status").value("COMPLETED"))
				.andExpect(jsonPath("$.items[0].answers[0].status").value("CHOSEN"));
		inbox(alice).andExpect(jsonPath("$.answers[0].status").value("SOLD"))
				.andExpect(jsonPath("$.answers[0].proceedsMinor").value(2328));
		assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE event_type = 'card.transferred'",
				Integer.class)).isEqualTo(1);
		pay(bob, trade).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));

		settle();
		assertThat(chainStatus(sale.card())).isEqualTo("CONFIRMED");
		assertThatThrownBy(() -> jdbc.update("UPDATE trade_order SET price_minor = 1 WHERE trade_id = ?", trade))
				.hasMessageContaining("never change");
	}

	@Test
	void ofTwoBuyersOneGetsTheCard() throws Exception {
		UUID card = openAndTakeCard(alice);
		Sale one = answered(bob, card, 2400);
		Sale two = answered(carol, card, 2600);
		CountDownLatch go = new CountDownLatch(1);
		try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
			Future<Integer> first = pool.submit(() -> {
				go.await();
				return confirm(bob, one).andReturn().getResponse().getStatus();
			});
			Future<Integer> second = pool.submit(() -> {
				go.await();
				return confirm(carol, two).andReturn().getResponse().getStatus();
			});
			go.countDown();
			assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
					.containsExactlyInAnyOrder(200, 409);
		}
		assertThat(jdbc.queryForObject("SELECT count(*) FROM trade_order WHERE adc_id = ?", Integer.class, card))
				.isEqualTo(1);
	}

	@Test
	void anUnpaidCardComesFreeAndTheBidOpensAgain() throws Exception {
		Sale sale = agreed(2400);
		confirm(bob, sale).andExpect(status().isOk());
		UUID first = tradeId(sale);
		jdbc.update("UPDATE trade_order SET expires_at = now() - interval '1 minute' WHERE trade_id = ?", first);
		pay(bob, first).andExpect(status().isConflict());
		trades.recover();
		assertThat(stateOf(first)).isEqualTo("EXPIRED");
		mine(bob).andExpect(jsonPath("$.items[0].status").value("OPEN"))
				.andExpect(jsonPath("$.items[0].answers.length()").value(1));

		confirm(bob, sale).andExpect(status().isOk());
		UUID second = tradeId(sale);
		as(bob, post(ME + "/trades/" + second + "/cancel")).andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("CANCELLED"));
		as(bob, post(ME + "/trades/" + second + "/cancel")).andExpect(status().isOk());

		// the bid's own time ran out while the buyer was at the till
		confirm(bob, sale).andExpect(status().isOk());
		jdbc.update("UPDATE bid SET expires_at = now() - interval '1 minute' WHERE bid_id = ?", sale.bid());
		as(bob, post(ME + "/trades/" + tradeId(sale) + "/cancel")).andExpect(status().isOk());
		mine(bob).andExpect(jsonPath("$.items[0].status").value("EXPIRED"));
		inbox(alice).andExpect(jsonPath("$.answers[0].status").value("CLOSED"));
		assertThat(reservations(sale.card())).isZero();
	}

	@Test
	void nobodyKeepsCardsReservedWithoutEverPaying() throws Exception {
		Sale sale = agreed(2400);
		for (int i = 0; i < 10; i++) {
			confirm(bob, sale).andExpect(status().isOk());
			as(bob, post(ME + "/trades/" + tradeId(sale) + "/cancel")).andExpect(status().isOk());
		}
		confirm(bob, sale).andExpect(status().isConflict())
				.andExpect(content().string("You left too many cards unpaid today. Try again tomorrow."));
	}

	@Test
	void declinedPaymentsCountAsUnpaidToo() throws Exception {
		Sale sale = agreed(2400);
		for (int i = 0; i < 10; i++) {
			UUID trade = started(sale, MockScenario.FAILURE);
			deliverPayments();
			assertThat(stateOf(trade)).isEqualTo("FAILED");
		}
		confirm(bob, sale).andExpect(status().isConflict())
				.andExpect(content().string("You left too many cards unpaid today. Try again tomorrow."));
	}

	@Test
	void aPackRefundedBeforeTheMoneyIsTakenCostsTheBuyerNothing() throws Exception {
		Sale sale = agreed(2400);
		UUID early = started(sale, MockScenario.SUCCESS);
		refundPack();
		deliverPayments();
		assertThat(stateOf(early)).isEqualTo("FAILED");
		assertThat(payment(early)).isEqualTo("VOIDED");
		// and nobody is asked to buy or sell it any more
		mine(bob).andExpect(jsonPath("$.items[0].answers").isEmpty());
		placed(carol, 2600);
		inbox(alice).andExpect(jsonPath("$.bids").isEmpty());
	}

	@Test
	void aPackRefundedAfterTheMoneyIsTakenSendsItBack() throws Exception {
		Sale sale = agreed(2500);
		UUID late = started(sale, MockScenario.SUCCESS);
		payments.drainEvents().forEach(router::onProviderEvent);
		refundPack();
		deliverPayments();
		assertThat(stateOf(late)).isEqualTo("REFUNDED");
		assertThat(holder(sale.card())).isEqualTo(alice.collectorId());
	}

	@Test
	void aFailedPaymentEndsTheSale() throws Exception {
		Sale sale = agreed(2400);
		UUID trade = started(sale, MockScenario.FAILURE);
		deliverPayments();
		assertThat(stateOf(trade)).isEqualTo("FAILED");
		assertThat(holder(sale.card())).isEqualTo(alice.collectorId());
		assertThat(reservations(sale.card())).isZero();
		mine(bob).andExpect(jsonPath("$.items[0].status").value("OPEN"));
	}

	@Test
	void anAuthorizationAfterCancellingIsVoided() throws Exception {
		Sale sale = agreed(2400);
		UUID trade = started(sale, MockScenario.SUCCESS);
		as(bob, post(ME + "/trades/" + trade + "/cancel")).andExpect(status().isOk());
		deliverPayments();
		assertThat(stateOf(trade)).isEqualTo("CANCELLED");
		assertThat(payment(trade)).isEqualTo("VOIDED");
	}

	@Test
	void aCardFrozenBeforeTheMoneyIsTakenCostsNothing() throws Exception {
		Sale sale = agreed(2400);
		UUID trade = started(sale, MockScenario.SUCCESS);
		freeze(sale.card(), true);
		deliverPayments();
		assertThat(stateOf(trade)).isEqualTo("FAILED");
		assertThat(payment(trade)).isEqualTo("VOIDED");
	}

	@Test
	void aCardFrozenAfterTheMoneyIsTakenIsRefunded() throws Exception {
		Sale sale = agreed(2400);
		UUID trade = started(sale, MockScenario.SUCCESS);
		// the authorization: the money is asked for, and its report is still under way
		payments.drainEvents().forEach(router::onProviderEvent);
		as(bob, post(ME + "/trades/" + trade + "/cancel")).andExpect(status().isConflict());
		freeze(sale.card(), true);
		deliverPayments();
		assertThat(stateOf(trade)).isEqualTo("REFUNDED");
		assertThat(payment(trade)).isEqualTo("REFUNDED");
		assertThat(holder(sale.card())).isEqualTo(alice.collectorId());
		freeze(sale.card(), false);
		confirm(bob, sale).andExpect(status().isOk());
	}

	@Test
	void aSuspendedSellerIsCheckedBeforeTheMoneyAndNotAfter() throws Exception {
		Sale sale = agreed(2400);
		suspend(alice, true);
		confirm(bob, sale).andExpect(status().isConflict());
		suspend(alice, false);
		UUID refused = started(sale, MockScenario.SUCCESS);
		suspend(alice, true);
		deliverPayments();
		assertThat(stateOf(refused)).isEqualTo("FAILED");
		assertThat(payment(refused)).isEqualTo("VOIDED");

		suspend(alice, false);
		UUID trade = started(sale, MockScenario.SUCCESS);
		payments.drainEvents().forEach(router::onProviderEvent);
		suspend(alice, true);
		deliverPayments();
		assertThat(stateOf(trade)).isEqualTo("COMPLETED");
		assertThat(holder(sale.card())).isEqualTo(bob.collectorId());
	}

	@Test
	void lostRepeatedAndReorderedReportsEndTheSame() throws Exception {
		Sale sale = agreed(2400);
		UUID trade = started(sale, MockScenario.DUPLICATE);
		payments.drainEvents();
		ReconciliationReport report = reconciliation.run();
		assertThat(report.orphans()).isZero();
		assertThat(report.mismatches()).isZero();
		// asked to take the money by now, and that report is lost too
		payments.drainEvents();
		trades.recover();
		assertThat(stateOf(trade)).isEqualTo("COMPLETED");
		deliverPayments();
		assertThat(reconciliation.run().mismatches()).isZero();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM card_transfer WHERE adc_id = ?", Integer.class, sale.card()))
				.isEqualTo(1);
	}

	@Test
	void reportsInTheWrongOrderOrForAnotherAmountDoNotDeliver() throws Exception {
		Sale sale = agreed(2400);
		UUID trade = started(sale, MockScenario.OUT_OF_ORDER);
		UUID attempt = attempt(trade);
		router.onProviderEvent(payments.forge("wrong-amount", attempt, PaymentEventType.CAPTURED, 1, "USD"));
		assertThat(stateOf(trade)).isEqualTo("PAYMENT_PENDING");
		// says the money is there; the provider itself does not
		router.onProviderEvent(payments.forge("too-early", attempt, PaymentEventType.CAPTURED, 2400, "USD"));
		assertThat(stateOf(trade)).isEqualTo("PAID");
		assertThat(holder(sale.card())).isEqualTo(alice.collectorId());
	}

	@Test
	void theSellerWithdrawsWhatTheyEarnedOnce() throws Exception {
		withdrawMoney(alice, "early").andExpect(status().isConflict())
				.andExpect(content().string("There is nothing to withdraw."));
		Sale sale = agreed(2400);
		UUID trade = started(sale, MockScenario.SUCCESS);
		assertThat(proceeds(alice)).contains("\"availableMinor\":0");
		deliverPayments();
		assertThat(proceeds(alice)).contains("\"availableMinor\":2328", "\"heldMinor\":0");
		assertThat(proceeds(bob)).contains("\"availableMinor\":0");

		suspend(alice, true);
		withdrawMoney(alice, "k").andExpect(status().isForbidden());
		suspend(alice, false);
		CountDownLatch go = new CountDownLatch(1);
		try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
			List<Future<Integer>> both = IntStream.range(0, 2).mapToObj(i -> pool.submit(() -> {
				go.await();
				return withdrawMoney(alice, "k" + i).andReturn().getResponse().getStatus();
			})).toList();
			go.countDown();
			assertThat(List.of(both.get(0).get(30, TimeUnit.SECONDS), both.get(1).get(30, TimeUnit.SECONDS)))
					.containsExactlyInAnyOrder(200, 409);
		}
		String key = jdbc.queryForObject("SELECT idempotency_key FROM seller_payout", String.class);
		withdrawMoney(alice, key).andExpect(status().isOk()).andExpect(jsonPath("$.availableMinor").value(0))
				.andExpect(jsonPath("$.payouts.length()").value(1))
				.andExpect(jsonPath("$.payouts[0].amountMinor").value(2328));
		assertThat(stateOf(trade)).isEqualTo("COMPLETED");
	}

	@Test
	void moneyThatWentBackIsNotPaidOut() throws Exception {
		Sale sale = agreed(2400);
		UUID trade = started(sale, MockScenario.SUCCESS);
		deliverPayments();
		router.onProviderEvent(payments.forge("late-refund", attempt(trade), PaymentEventType.REFUNDED, 2400, "USD"));
		assertThat(stateOf(trade)).as("the buyer keeps the card").isEqualTo("COMPLETED");
		assertThat(proceeds(alice)).contains("\"availableMinor\":0", "\"heldMinor\":2328");
		withdrawMoney(alice, "k").andExpect(status().isConflict());
	}

	// ---- helpers ----

	private void refundPack() {
		UUID attempt = jdbc.queryForObject("""
				SELECT a.attempt_id FROM payment_attempt a JOIN purchase_order o ON o.transaction_id = a.transaction_id
				WHERE o.order_id = ?
				""", UUID.class, order.orderId());
		router.onProviderEvent(payments.forge("pack-refund", attempt, PaymentEventType.REFUNDED, 499, "USD"));
	}

	private String proceeds(Collector seller) throws Exception {
		return text(as(seller, get(ME + "/proceeds")).andExpect(status().isOk()));
	}

	private ResultActions withdrawMoney(Collector seller, String key) throws Exception {
		return as(seller, post(ME + "/proceeds/withdraw").header("Idempotency-Key", key));
	}


	private Sale agreed(long price) throws Exception {
		return answered(bob, openAndTakeCard(alice), price);
	}

	private Sale answered(Collector buyer, UUID card, long price) throws Exception {
		UUID bid = placed(buyer, price);
		answer(alice, bid, card, price, price - Math.round(price * 0.026) - 10).andExpect(status().isOk());
		return new Sale(bid, answerId(bid), card);
	}

	private ResultActions confirm(Collector buyer, Sale sale) throws Exception {
		return as(buyer, post(ME + "/bids/" + sale.bid() + "/answers/" + sale.answer() + "/confirm"));
	}

	private ResultActions pay(Collector buyer, UUID trade) throws Exception {
		return as(buyer, post(ME + "/trades/" + trade + "/pay"));
	}

	/** Chosen and on its way to the provider, whose reports nobody has read yet. */
	private UUID started(Sale sale, MockScenario scenario) throws Exception {
		confirm(bob, sale).andExpect(status().isOk());
		UUID trade = tradeId(sale);
		payments.script(attempt(trade), scenario);
		pay(bob, trade).andExpect(status().isOk());
		return trade;
	}

	private UUID tradeId(Sale sale) {
		return jdbc.queryForObject("SELECT trade_id FROM bid WHERE bid_id = ?", UUID.class, sale.bid());
	}

	private UUID attempt(UUID trade) {
		return jdbc.queryForObject("SELECT attempt_id FROM trade_order WHERE trade_id = ?", UUID.class, trade);
	}

	private String stateOf(UUID trade) {
		return jdbc.queryForObject("SELECT status FROM trade_order WHERE trade_id = ?", String.class, trade);
	}

	private String payment(UUID trade) {
		return jdbc.queryForObject("SELECT payment_status FROM trade_order WHERE trade_id = ?", String.class, trade);
	}

	private int reservations(UUID card) {
		return jdbc.queryForObject("SELECT count(*) FROM card_reservation WHERE adc_id = ? AND status = 'ACTIVE'",
				Integer.class, card);
	}

	private void freeze(UUID card, boolean frozen) {
		jdbc.update("UPDATE adc SET asset_status = ? WHERE adc_id = ?", frozen ? "FROZEN" : "ACTIVE", card);
	}

	private void suspend(Collector collector, boolean suspended) {
		jdbc.update("UPDATE collector SET account_status = ? WHERE collector_id = ?", suspended ? "SUSPENDED" : "ACTIVE",
				collector.collectorId());
	}
}
