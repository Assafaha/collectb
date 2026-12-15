package com.example.collectb.custody;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.custody.model.CustodyWallet;
import com.example.collectb.custody.model.WalletStatus;
import com.example.collectb.custody.provider.SandboxScenario;
import com.example.collectb.custody.service.CustodyException;
import com.example.collectb.custody.service.CustodyPort;
import com.example.collectb.custody.service.CustodyUnavailableException;
import com.example.collectb.custody.service.IllegalWalletTransitionException;
import com.example.collectb.custody.service.WalletNotFoundException;

/** K-04: wallet resolve-or-create is idempotent and concurrency-safe, and every change stores its intent first. */
@SpringBootTest(properties = { "collectb.custody.provider=sandbox", "collectb.commerce.hold.sweep-enabled=false" })
@Import(PostgresTestcontainerConfiguration.class)
class CustodyServiceIT {

	@Autowired
	private CustodyPort custody;
	@Autowired
	private SandboxScenario scenario;
	@Autowired
	private JdbcTemplate jdbc;

	private final List<UUID> users = new ArrayList<>();
	private final List<UUID> collectors = new ArrayList<>();

	@BeforeEach
	void resetScenario() {
		scenario.reset();
	}

	@AfterEach
	void cleanUp() {
		scenario.reset();
		for (UUID collector : collectors) {
			jdbc.update("DELETE FROM custody_request WHERE collector_id = ?", collector);
			jdbc.update("DELETE FROM custodial_wallet WHERE custody_account_id IN "
					+ "(SELECT custody_account_id FROM custody_account WHERE collector_id = ?)", collector);
			jdbc.update("DELETE FROM custody_account WHERE collector_id = ?", collector);
			jdbc.update("DELETE FROM collector WHERE collector_id = ?", collector);
		}
		for (UUID user : users) {
			jdbc.update("DELETE FROM platform_user WHERE user_id = ?", user);
		}
	}

	private UUID collector() {
		UUID user = UUID.randomUUID();
		UUID collector = UUID.randomUUID();
		jdbc.update("INSERT INTO platform_user (user_id, email, display_name) VALUES (?, ?, 'Custody')", user,
				"custody-" + user + "@example.test");
		jdbc.update("INSERT INTO collector (collector_id, user_id, display_name) VALUES (?, ?, 'Custody')", collector,
				user);
		users.add(user);
		collectors.add(collector);
		return collector;
	}

	private static String key() {
		return "key-" + UUID.randomUUID();
	}

	private int count(String table, UUID collector) {
		String sql = switch (table) {
			case "wallets" -> "SELECT count(*) FROM custodial_wallet w JOIN custody_account a "
					+ "ON a.custody_account_id = w.custody_account_id WHERE a.collector_id = ?";
			case "accounts" -> "SELECT count(*) FROM custody_account WHERE collector_id = ?";
			default -> "SELECT count(*) FROM custody_request WHERE collector_id = ?";
		};
		return jdbc.queryForObject(sql, Integer.class, collector);
	}

	@Test
	void concurrentFirstCallsForOneCollectorCreateExactlyOneWallet() throws Exception {
		UUID collector = collector();
		int threads = 16;
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		try {
			CountDownLatch start = new CountDownLatch(1);
			List<Future<CustodyWallet>> calls = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				// half the callers share a key (a retry), half use their own
				String key = i % 2 == 0 ? "shared-" + collector : key();
				Callable<CustodyWallet> call = () -> {
					start.await();
					return custody.resolveOrCreateWallet(collector, key);
				};
				calls.add(pool.submit(call));
			}
			start.countDown();
			Set<UUID> ids = new HashSet<>();
			for (Future<CustodyWallet> call : calls) {
				CustodyWallet wallet = call.get();
				assertThat(wallet.collectorId()).isEqualTo(collector);
				assertThat(wallet.status()).isEqualTo(WalletStatus.ACTIVE);
				ids.add(wallet.walletId());
			}
			assertThat(ids).hasSize(1);
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(count("accounts", collector)).isEqualTo(1);
		assertThat(count("wallets", collector)).isEqualTo(1);
		assertThat(count("requests", collector)).isEqualTo(1 + threads / 2);
		assertThat(jdbc.queryForObject("SELECT wallet_address FROM custodial_wallet w JOIN custody_account a "
				+ "ON a.custody_account_id = w.custody_account_id WHERE a.collector_id = ?", String.class, collector))
				.matches("0x[0-9a-f]{40}");
	}

	@Test
	void theSameKeyReturnsTheSameWalletAndAnotherKeyFindsIt() {
		UUID collector = collector();
		String key = key();
		CustodyWallet first = custody.resolveOrCreateWallet(collector, key);
		assertThat(custody.resolveOrCreateWallet(collector, key)).isEqualTo(first);
		assertThat(custody.resolveOrCreateWallet(collector, key())).isEqualTo(first);
		assertThat(custody.findWallet(first.walletId())).contains(first);
		assertThat(custody.findWalletOfCollector(collector)).contains(first);
		assertThat(count("wallets", collector)).isEqualTo(1);
	}

	@Test
	void aKeyBelongsToOneCollector() {
		UUID one = collector();
		UUID other = collector();
		String key = key();
		custody.resolveOrCreateWallet(one, key);
		assertThatThrownBy(() -> custody.resolveOrCreateWallet(other, key)).isInstanceOf(CustodyException.class)
				.isNotInstanceOf(CustodyUnavailableException.class);
		assertThat(count("wallets", other)).isZero();
	}

	@Test
	void anUnknownCollectorIsRefusedAndLeavesNothing() {
		UUID nobody = UUID.randomUUID();
		assertThatThrownBy(() -> custody.resolveOrCreateWallet(nobody, key())).isInstanceOf(CustodyException.class);
		assertThat(count("accounts", nobody)).isZero();
	}

	@Test
	void aWalletStaysCreatedUntilTheProviderConfirmsAndTheNextCallPromotesIt() throws Exception {
		UUID collector = collector();
		scenario.confirmAfter(Duration.ofMillis(1500));
		String key = key();
		CustodyWallet created = custody.resolveOrCreateWallet(collector, key);
		assertThat(created.status()).isEqualTo(WalletStatus.CREATED);
		assertThat(custody.resolveOrCreateWallet(collector, key).status()).isEqualTo(WalletStatus.CREATED);
		Thread.sleep(1600);
		CustodyWallet active = custody.resolveOrCreateWallet(collector, key);
		assertThat(active.walletId()).isEqualTo(created.walletId());
		assertThat(active.status()).isEqualTo(WalletStatus.ACTIVE);
	}

	@Test
	void anUnavailableProviderLeavesTheIntentAndTheRetryFinishesIt() {
		UUID collector = collector();
		String key = key();
		scenario.failNext(1);
		assertThatThrownBy(() -> custody.resolveOrCreateWallet(collector, key))
				.isInstanceOf(CustodyUnavailableException.class);
		// the wallet was recorded before the provider was called
		CustodyWallet pending = custody.findWalletOfCollector(collector).orElseThrow();
		assertThat(pending.status()).isEqualTo(WalletStatus.CREATED);
		CustodyWallet done = custody.resolveOrCreateWallet(collector, key);
		assertThat(done.walletId()).isEqualTo(pending.walletId());
		assertThat(done.status()).isEqualTo(WalletStatus.ACTIVE);
		assertThat(count("wallets", collector)).isEqualTo(1);
	}

	@Test
	void aRefusingProviderGivesADefinitiveFailureAndNoDuplicateWallet() {
		UUID collector = collector();
		scenario.rejecting(true);
		assertThatThrownBy(() -> custody.resolveOrCreateWallet(collector, key())).isInstanceOf(CustodyException.class)
				.isNotInstanceOf(CustodyUnavailableException.class);
		scenario.rejecting(false);
		CustodyWallet wallet = custody.resolveOrCreateWallet(collector, key());
		assertThat(wallet.status()).isEqualTo(WalletStatus.ACTIVE);
		assertThat(count("wallets", collector)).isEqualTo(1);
	}

	@Test
	void theLifecycleFollowsTheTableAndEveryStepIsIdempotent() {
		UUID collector = collector();
		CustodyWallet wallet = custody.resolveOrCreateWallet(collector, key());
		UUID id = wallet.walletId();
		String freeze = key();
		assertThat(custody.suspend(id, "COMPLIANCE_HOLD", freeze).status()).isEqualTo(WalletStatus.SUSPENDED);
		assertThat(custody.suspend(id, "COMPLIANCE_HOLD", freeze).status()).isEqualTo(WalletStatus.SUSPENDED);
		// the same key for another change is refused
		assertThatThrownBy(() -> custody.reinstate(id, freeze)).isInstanceOf(CustodyException.class);
		// a suspended wallet cannot be suspended again, nor recovered before it is suspended
		assertThatThrownBy(() -> custody.suspend(id, "COMPLIANCE_HOLD", key()))
				.isInstanceOf(IllegalWalletTransitionException.class);
		assertThatThrownBy(() -> custody.completeRecovery(id, key()))
				.isInstanceOf(IllegalWalletTransitionException.class);
		assertThat(custody.beginRecovery(id, key()).status()).isEqualTo(WalletStatus.RECOVERY_PENDING);
		assertThat(custody.completeRecovery(id, key()).status()).isEqualTo(WalletStatus.ACTIVE);
		assertThat(custody.suspend(id, "COMPLIANCE_HOLD", key()).status()).isEqualTo(WalletStatus.SUSPENDED);
		assertThat(custody.reinstate(id, key()).status()).isEqualTo(WalletStatus.ACTIVE);
		String close = key();
		assertThat(custody.closeWallet(id, "ACCOUNT_CLOSED", close).status()).isEqualTo(WalletStatus.CLOSED);
		assertThat(custody.closeWallet(id, "ACCOUNT_CLOSED", close).status()).isEqualTo(WalletStatus.CLOSED);
		assertThatThrownBy(() -> custody.reinstate(id, key())).isInstanceOf(IllegalWalletTransitionException.class);
		// a collector whose only wallet is closed gets a new one
		CustodyWallet replacement = custody.resolveOrCreateWallet(collector, key());
		assertThat(replacement.walletId()).isNotEqualTo(id);
		assertThat(replacement.status()).isEqualTo(WalletStatus.ACTIVE);
		assertThat(custody.findWalletOfCollector(collector)).contains(replacement);
		assertThat(count("wallets", collector)).isEqualTo(2);
	}

	@Test
	void aFreezeBeforeTheProviderConfirmsIsAllowed() {
		UUID collector = collector();
		scenario.confirmAfter(Duration.ofHours(1));
		CustodyWallet created = custody.resolveOrCreateWallet(collector, key());
		assertThat(created.status()).isEqualTo(WalletStatus.CREATED);
		assertThat(custody.suspend(created.walletId(), "FRAUD_REVIEW", key()).status())
				.isEqualTo(WalletStatus.SUSPENDED);
	}

	@Test
	void aChangeInterruptedAtTheProviderIsFinishedByTheSameKey() {
		UUID collector = collector();
		CustodyWallet wallet = custody.resolveOrCreateWallet(collector, key());
		String key = key();
		scenario.failNext(1);
		assertThatThrownBy(() -> custody.suspend(wallet.walletId(), "COMPLIANCE_HOLD", key))
				.isInstanceOf(CustodyUnavailableException.class);
		assertThat(custody.findWallet(wallet.walletId())).get().extracting(CustodyWallet::status)
				.isEqualTo(WalletStatus.ACTIVE);
		// the intent was stored before the provider was called, and is still pending
		assertThat(jdbc.queryForObject("SELECT outcome FROM custody_request WHERE idempotency_key = ?", String.class, key))
				.isEqualTo("PENDING");
		// another change of the wallet waits until that one is finished
		assertThatThrownBy(() -> custody.closeWallet(wallet.walletId(), "ACCOUNT_CLOSED", key()))
				.isInstanceOf(CustodyUnavailableException.class);
		assertThat(custody.suspend(wallet.walletId(), "COMPLIANCE_HOLD", key).status())
				.isEqualTo(WalletStatus.SUSPENDED);
	}

	@Test
	void aKeyUsedForResolveIsRefusedForAChangeAndBack() {
		UUID collector = collector();
		String key = key();
		CustodyWallet wallet = custody.resolveOrCreateWallet(collector, key);
		assertThatThrownBy(() -> custody.suspend(wallet.walletId(), "COMPLIANCE_HOLD", key))
				.isInstanceOf(CustodyException.class);
		String change = key();
		custody.suspend(wallet.walletId(), "COMPLIANCE_HOLD", change);
		assertThatThrownBy(() -> custody.resolveOrCreateWallet(collector, change)).isInstanceOf(CustodyException.class);
	}

	@Test
	void aResolveKeyOfAClosedWalletStandsForTheReplacement() {
		UUID collector = collector();
		String key = key();
		CustodyWallet first = custody.resolveOrCreateWallet(collector, key);
		custody.closeWallet(first.walletId(), "ACCOUNT_CLOSED", key());
		CustodyWallet second = custody.resolveOrCreateWallet(collector, key);
		assertThat(second.walletId()).isNotEqualTo(first.walletId());
		assertThat(custody.resolveOrCreateWallet(collector, key)).isEqualTo(second);
	}

	@Test
	void aProviderRefusalOfAChangeIsReplayedAndLeavesTheWalletAlone() {
		UUID collector = collector();
		CustodyWallet wallet = custody.resolveOrCreateWallet(collector, key());
		String key = key();
		scenario.rejecting(true);
		assertThatThrownBy(() -> custody.suspend(wallet.walletId(), "COMPLIANCE_HOLD", key))
				.isInstanceOf(CustodyException.class).isNotInstanceOf(CustodyUnavailableException.class);
		scenario.rejecting(false);
		assertThatThrownBy(() -> custody.suspend(wallet.walletId(), "COMPLIANCE_HOLD", key))
				.isInstanceOf(CustodyException.class);
		assertThat(custody.findWallet(wallet.walletId())).get().extracting(CustodyWallet::status)
				.isEqualTo(WalletStatus.ACTIVE);
	}

	@Test
	void unknownWalletsAndBadInputAreRefused() {
		assertThatThrownBy(() -> custody.suspend(UUID.randomUUID(), "COMPLIANCE_HOLD", key()))
				.isInstanceOf(WalletNotFoundException.class);
		assertThat(custody.findWallet(UUID.randomUUID())).isEmpty();
		assertThat(custody.findWalletOfCollector(UUID.randomUUID())).isEmpty();
		UUID collector = collector();
		assertThatThrownBy(() -> custody.resolveOrCreateWallet(collector, " "))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> custody.resolveOrCreateWallet(collector, "k".repeat(201)))
				.isInstanceOf(IllegalArgumentException.class);
		CustodyWallet wallet = custody.resolveOrCreateWallet(collector, key());
		assertThatThrownBy(() -> custody.suspend(wallet.walletId(), "free text with spaces", key()))
				.isInstanceOf(IllegalArgumentException.class);
	}
}
