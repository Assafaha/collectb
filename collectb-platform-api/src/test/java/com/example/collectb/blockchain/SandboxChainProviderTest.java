package com.example.collectb.blockchain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.example.collectb.blockchain.model.ChainEventPage;
import com.example.collectb.blockchain.model.ChainEventState;
import com.example.collectb.blockchain.model.MintFailure;
import com.example.collectb.blockchain.model.MintItem;
import com.example.collectb.blockchain.model.MintState;
import com.example.collectb.blockchain.model.MintView;
import com.example.collectb.blockchain.model.ObservedChainEvent;
import com.example.collectb.blockchain.model.ProofHash;
import com.example.collectb.blockchain.model.WalletAddress;
import com.example.collectb.blockchain.provider.SandboxChainProvider;
import com.example.collectb.blockchain.provider.SandboxChainScenario;
import com.example.collectb.blockchain.service.BlockchainUnavailableException;
import com.example.collectb.blockchain.service.IdempotencyConflictException;

/** B-03: the sandbox chain is deterministic, confirms after N blocks, and can fail, replay and reorder. */
class SandboxChainProviderTest {

	static final class TestClock extends Clock {
		final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-15T10:00:00Z"));

		@Override
		public java.time.ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(java.time.ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now.get();
		}
	}

	private final TestClock clock = new TestClock();
	private final SandboxChainScenario scenario = new SandboxChainScenario();
	private final SandboxChainProvider chain = new SandboxChainProvider(clock, scenario);

	private static MintItem item() {
		return new MintItem(UUID.randomUUID(), new WalletAddress("0x" + "ab".repeat(20)), new ProofHash("cd".repeat(32)),
				new ProofHash("ef".repeat(32)));
	}

	private MintView only(String key, MintItem item) {
		return chain.findMint(key, item.adcId()).orElseThrow();
	}

	@Test
	void aMintIsSubmittedThenConfirmingThenConfirmedAfterNBlocks() {
		MintItem item = item();
		MintView submitted = chain.submitMints(List.of(item), "k1").get(0);
		assertThat(submitted.state()).isEqualTo(MintState.SUBMITTED);
		assertThat(submitted.requiredConfirmations()).isEqualTo(3);
		chain.mine(1);
		MintView seen = only("k1", item);
		assertThat(seen.state()).isEqualTo(MintState.CONFIRMING);
		assertThat(seen.confirmations()).isEqualTo(1);
		assertThat(seen.transactionHash()).isNotNull();
		assertThat(seen.token().tokenId()).isEqualTo("1");
		chain.mine(1);
		assertThat(only("k1", item).state()).isEqualTo(MintState.CONFIRMING);
		chain.mine(1);
		MintView done = only("k1", item);
		assertThat(done.state()).isEqualTo(MintState.CONFIRMED);
		assertThat(done.confirmations()).isEqualTo(3);
		assertThat(done.transactionHash()).isEqualTo(seen.transactionHash());
	}

	@Test
	void theNumberOfConfirmationsIsConfigurable() {
		scenario.requiredConfirmations(1);
		MintItem item = item();
		chain.submitMints(List.of(item), "k1");
		chain.mine(1);
		assertThat(only("k1", item).state()).isEqualTo(MintState.CONFIRMED);
		assertThatThrownBy(() -> scenario.requiredConfirmations(0)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void sameInputGivesTheSameTransactionInAnyInstance() {
		MintItem item = item();
		chain.submitMints(List.of(item), "k1");
		chain.mine(1);
		SandboxChainProvider other = new SandboxChainProvider(clock, new SandboxChainScenario());
		other.submitMints(List.of(item), "k1");
		other.mine(1);
		assertThat(other.findMint("k1", item.adcId()).orElseThrow()).isEqualTo(only("k1", item));
		assertThat(SandboxChainProvider.CONTRACT).isEqualTo(new SandboxChainProvider(clock, scenario).CONTRACT);
	}

	@Test
	void aRepeatedKeyReturnsTheSameMintAndOtherContentIsAConflict() {
		MintItem item = item();
		List<MintView> first = chain.submitMints(List.of(item), "k1");
		chain.mine(1);
		List<MintView> again = chain.submitMints(List.of(item), "k1");
		assertThat(first.get(0).state()).isEqualTo(MintState.SUBMITTED);
		assertThat(again.get(0).state()).isEqualTo(MintState.CONFIRMING);
		assertThat(again.get(0).token().tokenId()).isEqualTo("1");
		assertThatThrownBy(() -> chain.submitMints(List.of(item()), "k1")).isInstanceOf(IdempotencyConflictException.class);
		assertThat(chain.findMint("nope", item.adcId())).isEmpty();
		assertThat(chain.findMint("k1", UUID.randomUUID())).isEmpty();
	}

	@Test
	void aBatchIsOneTransactionWithOneLogPerItemInOrder() {
		List<MintItem> items = List.of(item(), item(), item());
		chain.submitMints(items, "pack-1");
		chain.mine(1);
		for (int i = 0; i < items.size(); i++) {
			MintView view = only("pack-1", items.get(i));
			assertThat(view.logIndex()).isEqualTo(i);
			assertThat(view.token().tokenId()).isEqualTo(String.valueOf(i + 1));
			assertThat(view.transactionHash()).isEqualTo(only("pack-1", items.get(0)).transactionHash());
		}
		assertThat(chain.events("", 100).events()).extracting(ObservedChainEvent::logIndex).containsExactly(0, 1, 2);
	}

	@Test
	void aRefusedSubmissionFailsAndCreatesNoToken() {
		scenario.rejecting(true);
		MintItem item = item();
		MintView refused = chain.submitMints(List.of(item), "k1").get(0);
		assertThat(refused.state()).isEqualTo(MintState.FAILED);
		assertThat(refused.failure()).isEqualTo(MintFailure.REJECTED);
		chain.mine(5);
		assertThat(only("k1", item).state()).isEqualTo(MintState.FAILED);
		assertThat(chain.events("", 10).events()).isEmpty();
		scenario.rejecting(false);
		assertThat(chain.submitMints(List.of(item()), "k2").get(0).token()).isNull();
		chain.mine(1);
		assertThat(chain.events("", 10).events()).hasSize(1).first().satisfies(e -> assertThat(e.token().tokenId())
				.as("the refused one took no token number").isEqualTo("1"));
	}

	@Test
	void aTransactionCanFailOnChainOnceIncluded() {
		scenario.failOnChainNext(1);
		MintItem item = item();
		assertThat(chain.submitMints(List.of(item), "k1").get(0).state()).isEqualTo(MintState.SUBMITTED);
		chain.mine(1);
		MintView failed = only("k1", item);
		assertThat(failed.state()).isEqualTo(MintState.FAILED);
		assertThat(failed.failure()).isEqualTo(MintFailure.CONTRACT_ERROR);
		MintItem next = item();
		chain.submitMints(List.of(next), "k2");
		chain.mine(1);
		assertThat(only("k2", next).state()).isEqualTo(MintState.CONFIRMING);
	}

	@Test
	void transientFailuresAreUnavailableAndTheRetryWithTheSameKeyWorks() {
		scenario.failNext(2);
		MintItem item = item();
		assertThatThrownBy(() -> chain.submitMints(List.of(item), "k1")).isInstanceOf(BlockchainUnavailableException.class);
		assertThatThrownBy(() -> chain.findMint("k1", item.adcId())).isInstanceOf(BlockchainUnavailableException.class);
		assertThat(chain.submitMints(List.of(item), "k1").get(0).state()).isEqualTo(MintState.SUBMITTED);
	}

	@Test
	void eventsFollowTheMintAndAnEmptyPageKeepsTheCursor() {
		MintItem item = item();
		assertThat(chain.events("", 10)).isEqualTo(new ChainEventPage(List.of(), ""));
		chain.submitMints(List.of(item), "k1");
		assertThat(chain.events("", 10).events()).as("nothing on-chain yet").isEmpty();
		chain.mine(1);
		ChainEventPage first = chain.events("", 10);
		assertThat(first.events()).singleElement().satisfies(e -> {
			assertThat(e.state()).isEqualTo(ChainEventState.CONFIRMING);
			assertThat(e.to()).isEqualTo(item.wallet());
			assertThat(e.from()).isNull();
			assertThat(e.blockNumber()).isEqualTo(1);
		});
		assertThat(chain.events(first.nextCursor(), 10)).isEqualTo(new ChainEventPage(List.of(), first.nextCursor()));
		chain.mine(2);
		ChainEventPage second = chain.events(first.nextCursor(), 10);
		assertThat(second.events()).singleElement().satisfies(e -> {
			assertThat(e.state()).isEqualTo(ChainEventState.CONFIRMED);
			assertThat(e.confirmations()).isEqualTo(3);
			assertThat(e.transactionHash()).isEqualTo(first.events().get(0).transactionHash());
		});
		assertThatThrownBy(() -> chain.events("", 0)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> chain.events("garbage", 10)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void eventPagesRespectTheLimit() {
		for (int i = 0; i < 5; i++) {
			chain.submitMints(List.of(item()), "k" + i);
		}
		chain.mine(1);
		ChainEventPage page = chain.events("", 2);
		assertThat(page.events()).hasSize(2);
		ChainEventPage next = chain.events(page.nextCursor(), 2);
		assertThat(next.events()).hasSize(2);
		assertThat(chain.events(next.nextCursor(), 2).events()).hasSize(1);
	}

	@Test
	void eventsCanBeRedeliveredOrDeliveredInReverse() {
		for (int i = 0; i < 3; i++) {
			chain.submitMints(List.of(item()), "k" + i);
		}
		chain.mine(1);
		ChainEventPage all = chain.events("", 10);
		scenario.redeliverNext(2);
		ChainEventPage again = chain.events(all.nextCursor(), 10);
		assertThat(again.events()).containsExactlyElementsOf(all.events().subList(1, 3));
		assertThat(again.nextCursor()).as("the cursor never goes back").isEqualTo(all.nextCursor());
		scenario.reorderEvents(true);
		assertThat(chain.events("", 10).events()).containsExactlyElementsOf(reversed(all.events()));
	}

	private static List<ObservedChainEvent> reversed(List<ObservedChainEvent> events) {
		return events.reversed();
	}

	@Test
	void aReorgDropsRecentTransactionsAndTheyComeBackUnderANewHash() {
		MintItem item = item();
		chain.submitMints(List.of(item), "k1");
		chain.mine(1);
		MintView before = only("k1", item);
		chain.reorg(1);
		MintView dropped = only("k1", item);
		assertThat(dropped.state()).isEqualTo(MintState.REVERTED);
		assertThat(dropped.transactionHash()).isNull();
		assertThat(chain.events("", 10).events()).extracting(ObservedChainEvent::state)
				.containsExactly(ChainEventState.CONFIRMING, ChainEventState.REVERTED);
		assertThat(chain.events("", 10).events().get(1).transactionHash()).isEqualTo(before.transactionHash());
		chain.mine(1);
		MintView back = only("k1", item);
		assertThat(back.state()).isEqualTo(MintState.CONFIRMING);
		assertThat(back.transactionHash()).isNotEqualTo(before.transactionHash());
		assertThat(back.token()).as("the token number survives").isEqualTo(before.token());
		chain.mine(2);
		assertThat(only("k1", item).state()).isEqualTo(MintState.CONFIRMED);
	}

	@Test
	void aReorgDeeperThanTheConfirmationsKeepsTheMintConfirmedButTheEventsReportTheRevert() {
		MintItem item = item();
		chain.submitMints(List.of(item), "k1");
		chain.mine(3);
		MintView confirmed = only("k1", item);
		assertThat(confirmed.state()).isEqualTo(MintState.CONFIRMED);
		chain.reorg(3);
		assertThat(only("k1", item)).as("a final state never moves back").isEqualTo(confirmed);
		chain.mine(1);
		assertThat(chain.events("", 10).events()).extracting(ObservedChainEvent::state).containsExactly(
				ChainEventState.CONFIRMING, ChainEventState.CONFIRMED, ChainEventState.REVERTED,
				ChainEventState.CONFIRMING);
	}

	@Test
	void aReorgOfOtherBlocksLeavesOlderTransactionsAlone() {
		MintItem old = item();
		chain.submitMints(List.of(old), "old");
		chain.mine(1);
		MintItem recent = item();
		chain.submitMints(List.of(recent), "recent");
		chain.mine(1);
		chain.reorg(1);
		assertThat(only("old", old).confirmations()).as("the height stays").isEqualTo(2);
		assertThat(only("recent", recent).state()).isEqualTo(MintState.REVERTED);
		assertThatThrownBy(() -> chain.reorg(0)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void aMintThatReachedNIsNotMovedByALaterChangeOfN() {
		MintItem item = item();
		chain.submitMints(List.of(item), "k1");
		scenario.requiredConfirmations(10);
		chain.mine(3);
		assertThat(only("k1", item).state()).as("N was 3 when it was submitted").isEqualTo(MintState.CONFIRMED);
	}

	@Test
	void aTransactionThatFailedOnChainIsFinalAndNotReorganised() {
		scenario.failOnChainNext(1);
		MintItem item = item();
		chain.submitMints(List.of(item), "k1");
		chain.mine(1);
		chain.reorg(1);
		MintView view = only("k1", item);
		assertThat(view.state()).isEqualTo(MintState.FAILED);
		assertThat(view.failure()).isEqualTo(MintFailure.CONTRACT_ERROR);
		assertThat(chain.events("", 10).events()).isEmpty();
	}

	@Test
	void aCallCanFailAfterTheChainAcceptedTheRequestAndTheRetryFindsIt() {
		scenario.failAfterSubmitNext(1);
		MintItem item = item();
		assertThatThrownBy(() -> chain.submitMints(List.of(item), "k1")).isInstanceOf(BlockchainUnavailableException.class);
		assertThat(chain.findMint("k1", item.adcId())).isPresent();
		assertThat(chain.submitMints(List.of(item), "k1").get(0).state()).isEqualTo(MintState.SUBMITTED);
		chain.mine(1);
		assertThat(chain.events("", 10).events()).hasSize(1);
	}

	@Test
	void aStalledTransactionStaysSubmittedUntilItExpires() {
		scenario.stallNext(1);
		MintItem item = item();
		chain.submitMints(List.of(item), "k1");
		chain.mine(10);
		assertThat(only("k1", item).state()).isEqualTo(MintState.SUBMITTED);
		chain.expireStalled();
		MintView expired = only("k1", item);
		assertThat(expired.state()).isEqualTo(MintState.FAILED);
		assertThat(expired.failure()).isEqualTo(MintFailure.EXPIRED);
		MintItem other = item();
		chain.submitMints(List.of(other), "k2");
		chain.mine(1);
		assertThat(only("k2", other).state()).as("only the stalled one").isEqualTo(MintState.CONFIRMING);
	}

	@Test
	void aRefusedKeyStaysRefusedEvenWhenTheChainRecovers() {
		scenario.rejecting(true);
		MintItem item = item();
		chain.submitMints(List.of(item), "k1");
		scenario.rejecting(false);
		assertThat(chain.submitMints(List.of(item), "k1").get(0).failure()).isEqualTo(MintFailure.REJECTED);
		assertThat(chain.submitMints(List.of(item), "k2").get(0).state()).isEqualTo(MintState.SUBMITTED);
	}

	@Test
	void aCursorFromAnEarlierRunRestartsTheStreamAndMalformedOnesAreRejected() {
		MintItem item = item();
		chain.submitMints(List.of(item), "k1");
		chain.mine(1);
		ChainEventPage page = chain.events("", 10);
		SandboxChainProvider restarted = new SandboxChainProvider(
				Clock.fixed(clock.instant().plusSeconds(60), ZoneOffset.UTC), new SandboxChainScenario());
		restarted.submitMints(List.of(item), "k1");
		restarted.mine(1);
		assertThat(restarted.events(page.nextCursor(), 10).events()).as("replayed from the start").hasSize(1);
		assertThatThrownBy(() -> chain.events("sbx:1", 10)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> chain.events("sbx:x:y", 10)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void aRedeliveryRequestIsKeptUntilThereIsSomethingToRedeliver() {
		MintItem item = item();
		chain.submitMints(List.of(item), "k1");
		scenario.redeliverNext(1);
		assertThat(chain.events("", 10).events()).isEmpty();
		chain.mine(1);
		ChainEventPage first = chain.events("", 10);
		assertThat(chain.events(first.nextCursor(), 10).events()).as("redelivered").hasSize(1);
	}

	@Test
	void theProviderChecksWhatThePortChecks() {
		assertThatThrownBy(() -> chain.submitMints(List.of(), "k")).isInstanceOf(IllegalArgumentException.class);
		MintItem item = item();
		assertThatThrownBy(() -> chain.submitMints(List.of(item, item), "k")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> chain.submitMints(List.of(item), "x".repeat(201))).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> chain.submitMints(List.of(item), " ")).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void withABlockTimeTheChainMovesWithTheClock() {
		scenario.blockTime(Duration.ofSeconds(10));
		MintItem item = item();
		chain.submitMints(List.of(item), "k1");
		assertThat(only("k1", item).state()).isEqualTo(MintState.SUBMITTED);
		clock.now.set(clock.now.get().plusSeconds(10));
		assertThat(only("k1", item).state()).isEqualTo(MintState.CONFIRMING);
		clock.now.set(clock.now.get().plusSeconds(25));
		assertThat(only("k1", item).state()).isEqualTo(MintState.CONFIRMED);
		assertThat(chain.head()).isEqualTo(3);
	}

	@Test
	void concurrentSubmissionsOfOneKeyCreateOneTransaction() throws Exception {
		MintItem item = item();
		var pool = java.util.concurrent.Executors.newFixedThreadPool(8);
		try {
			List<java.util.concurrent.Future<MintView>> results = new java.util.ArrayList<>();
			for (int i = 0; i < 16; i++) {
				results.add(pool.submit(() -> chain.submitMints(List.of(item), "same").get(0)));
			}
			for (var result : results) {
				assertThat(result.get().adcId()).isEqualTo(item.adcId());
			}
		}
		finally {
			pool.shutdownNow();
		}
		chain.mine(1);
		assertThat(chain.events("", 10).events()).hasSize(1);
	}

	@Test
	void theSandboxHoldsNoKeyMaterialAndItsReferencesLookPublic() {
		MintItem item = item();
		chain.submitMints(List.of(item), "k1");
		chain.mine(1);
		MintView view = only("k1", item);
		assertThat(view.transactionHash().value()).matches("0x[0-9a-f]{64}");
		assertThat(view.token().contract().value()).matches("0x[0-9a-f]{40}");
		assertThat(view.token().chain()).isEqualTo("sandbox-chain");
	}
}
