package com.example.collectb.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/**
 * TR-09: bids for single cards, with a card from an opened pack. What each side may learn matters as much as what
 * happens. The chain moves only when a test mines, and the jobs are stepped by hand.
 */
class BidIT extends MarketScenario {

	@Test
	void aBidReachesOwnersOnlyThroughCardsTheyCanSell() throws Exception {
		UUID template = templateInPack();
		place(bob, template, 2400, "k1").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("OPEN"));
		// the pack is still sealed: neither its owner nor the bidder may learn what is inside
		inbox(alice).andExpect(jsonPath("$.bids").isEmpty());
		String whileSealed = bidShape(bob);

		UUID card = openAndTakeCard(alice);
		inbox(alice).andExpect(jsonPath("$.bids.length()").value(1))
				.andExpect(jsonPath("$.bids[0].priceMinor").value(2400))
				.andExpect(jsonPath("$.bids[0].cards[0].adcId").value(card.toString()));
		inbox(carol).andExpect(jsonPath("$.bids").isEmpty());
		inbox(bob).andExpect(jsonPath("$.bids").isEmpty());
		assertThat(bidShape(bob)).as("the bidder is not told that someone owns it now").isEqualTo(whileSealed);

		// nor does a card on offer as a gift bring the bid
		as(alice, post(ME + "/adcs/" + card + "/gift").header("Idempotency-Key", "g")
				.contentType(MediaType.APPLICATION_JSON).content("{\"recipientCode\":\"" + codeOf(carol) + "\"}"))
				.andExpect(status().isOk());
		inbox(alice).andExpect(jsonPath("$.bids").isEmpty());
		assertThat(jdbc.queryForObject("SELECT payload::text FROM outbox_event WHERE event_type = 'bid.opened'",
				String.class)).matches("\\{\"bidId\": \"[0-9a-f-]{36}\"}");
	}

	@Test
	void aVisitorLearnsThatBiddingIsOpen() throws Exception {
		mockMvc.perform(get("/api/v1/catalog/bidding")).andExpect(status().isNoContent());
	}

	@Test
	void anOwnerAnswersWithOneCardAndSeesWhatTheyReceive() throws Exception {
		UUID card = openAndTakeCard(alice);
		UUID bid = placed(bob, 2400);
		// 2.6% of $24.00 is 62.4 cents, and 10 cents
		inbox(alice).andExpect(jsonPath("$.chargeBps").value(260)).andExpect(jsonPath("$.chargeFixedMinor").value(10));
		answer(alice, bid, card, 2400, 2400).andExpect(status().isConflict())
				.andExpect(content().string("What you would receive has changed. Check it and answer again."));
		answer(alice, bid, card, 2300, 2230).andExpect(status().isBadRequest());
		String body = text(answer(alice, bid, card, 2400, 2328).andExpect(status().isOk())
				.andExpect(jsonPath("$.chargeMinor").value(72)).andExpect(jsonPath("$.status").value("OFFERED")));
		assertThat(text(answer(alice, bid, card, 2400, 2328).andExpect(status().isOk()))).as("a repeat").isEqualTo(body);
		answer(alice, bid, card, 3000, 2912).andExpect(status().isConflict());
		inbox(alice).andExpect(jsonPath("$.bids").isEmpty()).andExpect(jsonPath("$.answers.length()").value(1));

		String seen = text(mine(bob).andExpect(jsonPath("$.items[0].answers.length()").value(1))
				.andExpect(jsonPath("$.items[0].answers[0].priceMinor").value(2400)));
		assertThat(seen).doesNotContain(card.toString(), alice.collectorId().toString(), "chargeMinor", "Mover");
		assertThat(text(inbox(alice))).doesNotContain(bob.collectorId().toString(), "Mover");

		UUID answer = answerId(bid);
		withdrawAnswer(bob, answer).andExpect(status().isNotFound());
		withdrawAnswer(alice, answer).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WITHDRAWN"));
		mine(bob).andExpect(jsonPath("$.items[0].answers").isEmpty());
		// and may ask another price instead
		answer(alice, bid, card, 3000, 2912).andExpect(status().isOk());
	}

	@Test
	void anAnswerCountsOnlyWhileItsCardCanBeSold() throws Exception {
		UUID card = openAndTakeCard(alice);
		UUID bid = placed(bob, 2400);
		answer(alice, bid, card, 2400, 2328).andExpect(status().isOk());
		jdbc.update("UPDATE adc SET asset_status = 'FROZEN' WHERE adc_id = ?", card);
		mine(bob).andExpect(jsonPath("$.items[0].answers").isEmpty());
		inbox(alice).andExpect(jsonPath("$.answers[0].available").value(false));
		jdbc.update("UPDATE adc SET asset_status = 'ACTIVE' WHERE adc_id = ?", card);
		mine(bob).andExpect(jsonPath("$.items[0].answers.length()").value(1));
		// as if it had been sold and bought back since
		jdbc.update("UPDATE ownership_record SET valid_from = now() WHERE adc_id = ? AND valid_to IS NULL", card);
		mine(bob).andExpect(jsonPath("$.items[0].answers").isEmpty());
		// the old answer is not in the way of a new one
		inbox(alice).andExpect(jsonPath("$.bids.length()").value(1));
		answer(alice, bid, card, 2400, 2328).andExpect(status().isOk());
		mine(bob).andExpect(jsonPath("$.items[0].answers.length()").value(1));
		inbox(alice).andExpect(jsonPath("$.bids").isEmpty());
	}

	@Test
	void aSealedForeignOrUnknownCardGetsTheSameAnswer() throws Exception {
		UUID bid = placed(bob, 2400);
		UUID sealed = jdbc.queryForObject("SELECT adc_id FROM pack_adc WHERE pack_id = ? AND position = 1", UUID.class,
				order.packId());
		String unknown = text(answer(alice, bid, UUID.randomUUID(), 2400, 2328).andExpect(status().isNotFound()));
		assertThat(text(answer(alice, bid, sealed, 2400, 2328).andExpect(status().isNotFound()))).isEqualTo(unknown);
		openAndTakeCard(alice);
		assertThat(text(answer(carol, bid, sealed, 2400, 2328).andExpect(status().isNotFound()))).isEqualTo(unknown);
		UUID other = jdbc.queryForObject("SELECT adc_id FROM pack_adc WHERE pack_id = ? AND position = 2", UUID.class,
				order.packId());
		assertThat(text(answer(alice, bid, other, 2400, 2328).andExpect(status().isNotFound())))
				.as("another card of theirs").isEqualTo(unknown);
		answer(bob, bid, sealed, 2400, 2328).andExpect(status().isNotFound());
	}

	@Test
	void placingIsRepeatableAndLimited() throws Exception {
		UUID template = templateInPack();
		String first = text(place(bob, template, 2400, "same").andExpect(status().isOk()));
		assertThat(text(place(bob, template, 2400, "same").andExpect(status().isOk()))).isEqualTo(first);
		place(bob, template, 2500, "same").andExpect(status().isConflict());
		place(bob, UUID.randomUUID(), 2400, "x").andExpect(status().isNotFound());
		place(bob, template, 99, "x").andExpect(status().isBadRequest());
		place(bob, template, 1_000_001, "x").andExpect(status().isBadRequest());
		for (int i = 0; i < 9; i++) {
			place(bob, template, 2400, "n" + i).andExpect(status().isOk());
		}
		place(bob, template, 2400, "eleventh").andExpect(status().isConflict())
				.andExpect(content().string("You already have 10 open bids. Withdraw one or wait."));
		UUID mine = UUID.fromString(first.split("\"")[3]);
		withdraw(carol, mine).andExpect(status().isNotFound());
		withdraw(bob, mine).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WITHDRAWN"));
		place(bob, template, 2400, "eleventh").andExpect(status().isOk());
	}

	@Test
	void buyersAndSellersPassTheAgeAndPlaceChecks() throws Exception {
		UUID card = openAndTakeCard(alice);
		UUID bid = placed(bob, 2400);
		jdbc.update("UPDATE collector SET birth_date = current_date - 6000 WHERE collector_id IN (?, ?)",
				alice.collectorId(), carol.collectorId());
		answer(alice, bid, card, 2400, 2328).andExpect(status().isForbidden())
				.andExpect(content().string("Only adults can buy and sell cards."));
		place(carol, templateInPack(), 2400, "k").andExpect(status().isForbidden());
		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED' WHERE collector_id = ?", bob.collectorId());
		place(bob, templateInPack(), 2400, "k").andExpect(status().isForbidden());
	}

	@Test
	void anEndedOrDismissedBidIsGone() throws Exception {
		UUID card = openAndTakeCard(alice);
		UUID bid = placed(bob, 2400);
		dismiss(carol, bid).andExpect(status().isNotFound());
		dismiss(alice, bid).andExpect(status().isNoContent());
		inbox(alice).andExpect(jsonPath("$.bids").isEmpty());

		answer(alice, bid, card, 2400, 2328).andExpect(status().isOk());
		jdbc.update("UPDATE bid SET expires_at = now() - interval '1 minute' WHERE bid_id = ?", bid);
		mine(bob).andExpect(jsonPath("$.items[0].status").value("EXPIRED"))
				.andExpect(jsonPath("$.items[0].answers").isEmpty());
		assertThat(bids.expireDue(10)).isEqualTo(1);
		inbox(alice).andExpect(jsonPath("$.answers[0].status").value("CLOSED"));
		withdraw(bob, bid).andExpect(status().isConflict());
	}
}
