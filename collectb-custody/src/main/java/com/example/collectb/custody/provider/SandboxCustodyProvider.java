package com.example.collectb.custody.provider;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.example.collectb.custody.model.WalletStatus;
import com.example.collectb.custody.service.CustodyException;
import com.example.collectb.custody.service.CustodyUnavailableException;

/**
 * In-process fake custody provider (K-03, decision D-03): deterministic, no network, no keys. References and addresses
 * are derived from the request keys, so the same input always gives the same wallet; a wallet stays CREATED for
 * {@link SandboxScenario#confirmAfter} and then reads ACTIVE. The scenario can inject slowness, transient failures
 * and definitive refusals. State lives in memory and is lost on restart, which is why it is for development and tests
 * only (a startup guard in the application refuses it in production).
 *
 * <p>The "address" is the first 20 bytes of a hash, shaped like a public address; nothing here is a key.
 */
public final class SandboxCustodyProvider implements CustodyProvider {

	private final Clock clock;
	private final SandboxScenario scenario;
	private final Map<String, Wallet> wallets = new ConcurrentHashMap<>();
	private final Map<String, String> createKeys = new ConcurrentHashMap<>();
	private final Map<String, WalletStatus> statusKeys = new ConcurrentHashMap<>();

	public SandboxCustodyProvider(Clock clock, SandboxScenario scenario) {
		this.clock = Objects.requireNonNull(clock, "clock");
		this.scenario = Objects.requireNonNull(scenario, "scenario");
	}

	public SandboxScenario scenario() {
		return scenario;
	}

	@Override
	public ProviderWallet createWallet(String accountKey, String requestKey) {
		require(accountKey, "accountKey");
		require(requestKey, "requestKey");
		simulateProvider();
		String ref = "sbx-w-" + hash("wallet", requestKey).substring(0, 24);
		String owner = createKeys.putIfAbsent(requestKey, accountKey);
		if (owner != null && !owner.equals(accountKey)) {
			throw new CustodyException("The request key was already used for another account");
		}
		Wallet wallet = wallets.computeIfAbsent(ref, r -> new Wallet(
				"sbx-a-" + hash("account", accountKey).substring(0, 24), r,
				"0x" + hash("address", requestKey).substring(0, 40), clock.instant()));
		return view(wallet);
	}

	@Override
	public Optional<ProviderWallet> findWallet(String providerWalletRef) {
		simulateProvider();
		return Optional.ofNullable(wallets.get(providerWalletRef)).map(this::view);
	}

	@Override
	public ProviderWallet changeStatus(String providerWalletRef, WalletStatus target, String requestKey) {
		require(providerWalletRef, "providerWalletRef");
		Objects.requireNonNull(target, "target");
		require(requestKey, "requestKey");
		simulateProvider();
		Wallet wallet = wallets.get(providerWalletRef);
		if (wallet == null) {
			throw new CustodyException("Unknown wallet");
		}
		String key = providerWalletRef + ":" + requestKey;
		synchronized (wallet) {
			WalletStatus earlier = statusKeys.get(key);
			if (earlier != null) {
				if (earlier != target) {
					throw new CustodyException("The request key was already used for another change");
				}
				return view(wallet);
			}
			WalletStatus current = current(wallet);
			if (current != target) {
				if (!current.canMoveTo(target)) {
					throw new CustodyException("The provider does not allow that change");
				}
				wallet.status = target;
			}
			statusKeys.put(key, target);
			return view(wallet);
		}
	}

	private void simulateProvider() {
		var latency = scenario.latency();
		if (!latency.isZero()) {
			try {
				Thread.sleep(latency);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new CustodyUnavailableException("The provider did not answer");
			}
		}
		if (scenario.rejecting()) {
			throw new CustodyException("The provider refused the request");
		}
		if (scenario.takeTransientFailure()) {
			throw new CustodyUnavailableException("The provider is unavailable");
		}
	}

	private ProviderWallet view(Wallet wallet) {
		synchronized (wallet) {
			return new ProviderWallet(wallet.accountRef, wallet.walletRef, wallet.address, current(wallet));
		}
	}

	/** Applies the confirmation delay lazily; must be called holding the wallet's lock. */
	private WalletStatus current(Wallet wallet) {
		if (wallet.status == WalletStatus.CREATED
				&& !clock.instant().isBefore(wallet.createdAt.plus(scenario.confirmAfter()))) {
			wallet.status = WalletStatus.ACTIVE;
		}
		return wallet.status;
	}

	private static void require(String value, String name) {
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException(name + " is required");
		}
	}

	private static String hash(String purpose, String value) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256")
					.digest(("collectb-sandbox-custody:" + purpose + ":" + value).getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	private static final class Wallet {

		final String accountRef;
		final String walletRef;
		final String address;
		final Instant createdAt;
		WalletStatus status = WalletStatus.CREATED;

		Wallet(String accountRef, String walletRef, String address, Instant createdAt) {
			this.accountRef = accountRef;
			this.walletRef = walletRef;
			this.address = address;
			this.createdAt = createdAt;
		}
	}
}
