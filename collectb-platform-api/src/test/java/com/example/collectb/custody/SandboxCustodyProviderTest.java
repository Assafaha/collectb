package com.example.collectb.custody;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.example.collectb.custody.model.WalletStatus;
import com.example.collectb.custody.provider.ProviderWallet;
import com.example.collectb.custody.provider.SandboxCustodyProvider;
import com.example.collectb.custody.provider.SandboxScenario;
import com.example.collectb.custody.service.CustodyException;
import com.example.collectb.custody.service.CustodyUnavailableException;

/** K-03: the sandbox custody provider is deterministic and can be made to fail or lag. */
class SandboxCustodyProviderTest {

	/** A clock the test moves by hand. */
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
	private final SandboxScenario scenario = new SandboxScenario();
	private final SandboxCustodyProvider provider = new SandboxCustodyProvider(clock, scenario);
	private final String collector = UUID.randomUUID().toString();

	@Test
	void sameInputGivesTheSameWalletInAnyInstance() {
		ProviderWallet first = provider.createWallet(collector, "issue-1");
		ProviderWallet again = provider.createWallet(collector, "issue-1");
		ProviderWallet other = new SandboxCustodyProvider(clock, new SandboxScenario()).createWallet(collector, "issue-1");
		assertThat(again).isEqualTo(first);
		assertThat(other).isEqualTo(first);
		assertThat(first.walletAddress()).matches("0x[0-9a-f]{40}");
		assertThat(first.status()).isEqualTo(WalletStatus.ACTIVE);
		assertThat(provider.createWallet(collector, "issue-2").walletAddress()).isNotEqualTo(first.walletAddress());
		assertThat(provider.createWallet(UUID.randomUUID().toString(), "issue-3").providerAccountRef())
				.isNotEqualTo(first.providerAccountRef());
	}

	@Test
	void aRequestKeyBelongsToOneAccount() {
		provider.createWallet(collector, "issue-1");
		assertThatThrownBy(() -> provider.createWallet(UUID.randomUUID().toString(), "issue-1"))
				.isInstanceOf(CustodyException.class).isNotInstanceOf(CustodyUnavailableException.class);
	}

	@Test
	void aWalletStaysCreatedUntilTheConfirmationDelayPasses() {
		scenario.confirmAfter(Duration.ofSeconds(30));
		ProviderWallet created = provider.createWallet(collector, "issue-1");
		assertThat(created.status()).isEqualTo(WalletStatus.CREATED);
		clock.now.set(clock.now.get().plusSeconds(29));
		assertThat(provider.findWallet(created.providerWalletRef())).get().extracting(ProviderWallet::status)
				.isEqualTo(WalletStatus.CREATED);
		clock.now.set(clock.now.get().plusSeconds(1));
		assertThat(provider.findWallet(created.providerWalletRef())).get().extracting(ProviderWallet::status)
				.isEqualTo(WalletStatus.ACTIVE);
		assertThat(provider.createWallet(collector, "issue-1").status()).isEqualTo(WalletStatus.ACTIVE);
	}

	@Test
	void injectedTransientFailuresStopAfterTheirCountAndCreateNothing() {
		scenario.failNext(2);
		assertThatThrownBy(() -> provider.createWallet(collector, "issue-1"))
				.isInstanceOf(CustodyUnavailableException.class);
		assertThatThrownBy(() -> provider.findWallet("sbx-w-x")).isInstanceOf(CustodyUnavailableException.class);
		// the failed calls created nothing
		assertThat(provider.findWallet(provider.createWallet(collector, "issue-1").providerWalletRef())).isPresent();
		ProviderWallet wallet = provider.createWallet(collector, "issue-1");
		assertThat(wallet.status()).isEqualTo(WalletStatus.ACTIVE);
	}

	@Test
	void rejectionIsDefinitiveUntilSwitchedOff() {
		scenario.rejecting(true);
		assertThatThrownBy(() -> provider.createWallet(collector, "issue-1")).isInstanceOf(CustodyException.class)
				.isNotInstanceOf(CustodyUnavailableException.class);
		scenario.reset();
		assertThat(provider.createWallet(collector, "issue-1").status()).isEqualTo(WalletStatus.ACTIVE);
	}

	@Test
	void latencyMakesEveryCallSlow() {
		scenario.latency(Duration.ofMillis(150));
		long start = System.nanoTime();
		provider.createWallet(collector, "issue-1");
		assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(140));
	}

	@Test
	void anInterruptedCallIsUnavailableAndKeepsTheInterrupt() {
		scenario.latency(Duration.ofSeconds(30));
		Thread.currentThread().interrupt();
		try {
			assertThatThrownBy(() -> provider.createWallet(collector, "issue-1"))
					.isInstanceOf(CustodyUnavailableException.class);
			assertThat(Thread.currentThread().isInterrupted()).isTrue();
		}
		finally {
			Thread.interrupted();
		}
	}

	@Test
	void statusChangesFollowTheLifecycleAndAreIdempotentByKey() {
		ProviderWallet wallet = provider.createWallet(collector, "issue-1");
		String ref = wallet.providerWalletRef();
		assertThat(provider.changeStatus(ref, WalletStatus.SUSPENDED, "freeze-1").status())
				.isEqualTo(WalletStatus.SUSPENDED);
		// the same key again changes nothing and reports the same
		assertThat(provider.changeStatus(ref, WalletStatus.SUSPENDED, "freeze-1").status())
				.isEqualTo(WalletStatus.SUSPENDED);
		assertThatThrownBy(() -> provider.changeStatus(ref, WalletStatus.ACTIVE, "freeze-1"))
				.isInstanceOf(CustodyException.class);
		assertThatThrownBy(() -> provider.changeStatus(ref, WalletStatus.CREATED, "x-1"))
				.isInstanceOf(CustodyException.class);
		provider.changeStatus(ref, WalletStatus.CLOSED, "close-1");
		assertThatThrownBy(() -> provider.changeStatus(ref, WalletStatus.ACTIVE, "back-1"))
				.isInstanceOf(CustodyException.class);
		assertThatThrownBy(() -> provider.changeStatus("sbx-w-unknown", WalletStatus.SUSPENDED, "k"))
				.isInstanceOf(CustodyException.class);
	}

	@Test
	void aFreezeBeforeConfirmationSticks() {
		scenario.confirmAfter(Duration.ofSeconds(10));
		String ref = provider.createWallet(collector, "issue-1").providerWalletRef();
		provider.changeStatus(ref, WalletStatus.SUSPENDED, "freeze-1");
		clock.now.set(clock.now.get().plusSeconds(60));
		assertThat(provider.findWallet(ref)).get().extracting(ProviderWallet::status).isEqualTo(WalletStatus.SUSPENDED);
	}

	@Test
	void concurrentCallsWithOneKeyGiveOneWalletAndOneChange() throws Exception {
		var pool = java.util.concurrent.Executors.newFixedThreadPool(8);
		try {
			var refs = new java.util.ArrayList<java.util.concurrent.Future<String>>();
			for (int i = 0; i < 32; i++) {
				refs.add(pool.submit(() -> provider.createWallet(collector, "issue-1").providerWalletRef()));
			}
			var distinct = new java.util.HashSet<String>();
			for (var f : refs) {
				distinct.add(f.get());
			}
			assertThat(distinct).hasSize(1);
			String ref = distinct.iterator().next();
			var changes = new java.util.ArrayList<java.util.concurrent.Future<WalletStatus>>();
			for (int i = 0; i < 32; i++) {
				changes.add(pool.submit(() -> provider.changeStatus(ref, WalletStatus.SUSPENDED, "freeze-1").status()));
			}
			for (var f : changes) {
				assertThat(f.get()).isEqualTo(WalletStatus.SUSPENDED);
			}
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void unknownWalletIsEmpty() {
		assertThat(provider.findWallet("sbx-w-unknown")).isEmpty();
	}

	@Test
	void blankKeysAreRefused() {
		assertThatThrownBy(() -> provider.createWallet(collector, " ")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> provider.createWallet(null, "k")).isInstanceOf(IllegalArgumentException.class);
	}
}
