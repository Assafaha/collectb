package com.example.collectb.blockchain.provider;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.example.collectb.blockchain.model.BurnItem;
import com.example.collectb.blockchain.model.BurnView;
import com.example.collectb.blockchain.model.ChainEventPage;
import com.example.collectb.blockchain.model.ChainEventState;
import com.example.collectb.blockchain.model.ChainEventType;
import com.example.collectb.blockchain.model.MintFailure;
import com.example.collectb.blockchain.model.MintItem;
import com.example.collectb.blockchain.model.MintState;
import com.example.collectb.blockchain.model.MintView;
import com.example.collectb.blockchain.model.ObservedChainEvent;
import com.example.collectb.blockchain.model.TokenRef;
import com.example.collectb.blockchain.model.TransactionHash;
import com.example.collectb.blockchain.model.TransferView;
import com.example.collectb.blockchain.model.WalletAddress;
import com.example.collectb.blockchain.service.BlockchainUnavailableException;
import com.example.collectb.blockchain.service.IdempotencyConflictException;

/**
 * In-process fake chain (B-03, decision D-03): deterministic, no network, no keys. It has numbered blocks. A
 * submission is included in the next block, and a mint is CONFIRMING with 1 to N-1 confirmations and CONFIRMED from
 * N (the N in force when it was submitted, {@link SandboxChainScenario#requiredConfirmations}). With a block time of
 * zero the chain moves only on {@link #mine}, so tests decide exactly when things happen. The scenario can inject
 * slowness, unavailability (also after the chain accepted the request), refusals, on-chain failures, transactions that
 * never get included, a reorganisation ({@link #reorg}), and duplicate or reversed event delivery. Hashes derive from
 * the request keys and events appear in submission order, so the same input gives the same transactions and events.
 *
 * <p>Two rules keep the sandbox inside the port's state machine: a mint that reached CONFIRMED stays CONFIRMED in
 * {@link #findMint} even if a deep reorganisation later drops its transaction (the event stream still reports the
 * revert, which is the mismatch reconciliation must flag), and a transaction that failed on-chain is final and never
 * reorganised.
 *
 * <p>State is in memory and lost on restart, which is why it is for development and tests only (a startup guard
 * refuses it in production). Cursors carry the run's epoch, so a cursor from an earlier run restarts the stream at the
 * beginning (a safe replay); give {@link SandboxChainScenario#firstTokenNumber} a start no earlier run could have
 * reached, so token numbers stay unique across restarts. Calls are serialized on the chain: it is a test double, not a
 * throughput model; simulated latency is spent before taking the lock.
 */
public final class SandboxChainProvider implements ChainProvider {

	/** The chain and contract every sandbox token lives on. */
	public static final String CHAIN = "sandbox-chain";
	public static final WalletAddress CONTRACT = new WalletAddress("0x" + hash("contract", "collectb").substring(0, 40));

	private static final int MAX_ITEMS = 500;
	private static final int MAX_KEY = 200;

	private final Clock clock;
	private final SandboxChainScenario scenario;
	private final Instant start;
	private final String epoch;
	private long head = 0;
	private long nextToken;
	private final Map<String, Submission> submissions = new LinkedHashMap<>();
	private final Map<String, TransferSubmission> transfers = new LinkedHashMap<>();
	/** A burn runs through the chain like a transfer to nobody: {@code to} is null. */
	private final Map<String, TransferSubmission> burns = new LinkedHashMap<>();
	private final List<ObservedChainEvent> log = new ArrayList<>();

	public SandboxChainProvider(Clock clock, SandboxChainScenario scenario) {
		this.clock = Objects.requireNonNull(clock, "clock");
		this.scenario = Objects.requireNonNull(scenario, "scenario");
		this.start = clock.instant();
		this.epoch = Long.toHexString(start.toEpochMilli());
		this.nextToken = scenario.firstTokenNumber();
	}

	public SandboxChainScenario scenario() {
		return scenario;
	}

	/** Adds {@code blocks} blocks; every transaction waiting for inclusion goes into the first of them. */
	public synchronized void mine(int blocks) {
		if (blocks < 0) {
			throw new IllegalArgumentException("blocks must be zero or more");
		}
		for (int i = 0; i < blocks; i++) {
			addBlock();
			settle();
		}
	}

	/**
	 * Replaces the last {@code depth} blocks with empty ones: every transaction included in them goes back to waiting
	 * (its event is reported REVERTED, and the next block includes it again under a new transaction hash). The height
	 * stays, so older transactions keep their confirmations. A transaction that failed on-chain is not affected.
	 */
	public synchronized void reorg(int depth) {
		if (depth < 1) {
			throw new IllegalArgumentException("depth must be at least 1");
		}
		advanceByClock();
		long fork = head - depth;
		for (Submission submission : submissions.values()) {
			if (submission.includedAt > 0 && submission.includedAt > fork && !submission.failsOnChain) {
				submission.droppedHash = submission.hash();
				submission.droppedBlock = submission.includedAt;
				submission.includedAt = 0;
				submission.attempt++;
			}
		}
		for (TransferSubmission transfer : moves()) {
			if (transfer.includedAt > 0 && transfer.includedAt > fork && !transfer.failsOnChain) {
				transfer.droppedHash = transfer.hash();
				transfer.droppedBlock = transfer.includedAt;
				transfer.includedAt = 0;
				transfer.attempt++;
			}
		}
		settle();
	}

	/** Ends every stalled transaction (see {@code stallNext}) as FAILED with {@link MintFailure#EXPIRED}. */
	public synchronized void expireStalled() {
		for (Submission submission : submissions.values()) {
			if (submission.stalled) {
				submission.expired = true;
			}
		}
		for (TransferSubmission transfer : moves()) {
			if (transfer.stalled) {
				transfer.expired = true;
			}
		}
	}

	public synchronized long head() {
		advanceByClock();
		return head;
	}

	@Override
	public List<MintView> submitMints(List<MintItem> items, String requestKey) {
		require(requestKey, "requestKey");
		Objects.requireNonNull(items, "items");
		if (requestKey.length() > MAX_KEY) {
			throw new IllegalArgumentException("requestKey is at most " + MAX_KEY + " characters");
		}
		if (items.isEmpty() || items.size() > MAX_ITEMS) {
			throw new IllegalArgumentException("between 1 and " + MAX_ITEMS + " items are required");
		}
		Set<UUID> seen = new HashSet<>();
		for (MintItem item : items) {
			if (!seen.add(item.adcId())) {
				throw new IllegalArgumentException("an ADC appears twice in the batch");
			}
		}
		simulateProvider();
		synchronized (this) {
			advanceByClock();
			String fingerprint = fingerprint(items);
			Submission existing = submissions.get(requestKey);
			if (existing != null) {
				if (!existing.fingerprint.equals(fingerprint)) {
					throw new IdempotencyConflictException("The request key was already used with other content");
				}
				return views(existing);
			}
			boolean refused = scenario.rejecting();
			Submission submission = new Submission(requestKey, fingerprint, items, scenario.requiredConfirmations(),
					refused, !refused && scenario.takeChainFailure(), !refused && scenario.takeStall());
			if (!refused) {
				for (int i = 0; i < items.size(); i++) {
					submission.tokens[i] = nextToken++;
				}
			}
			submissions.put(requestKey, submission);
			if (scenario.takeAfterSubmitFailure()) {
				throw new BlockchainUnavailableException("The chain did not answer");
			}
			return views(submission);
		}
	}

	@Override
	public Optional<MintView> findMint(String requestKey, UUID adcId) {
		require(requestKey, "requestKey");
		Objects.requireNonNull(adcId, "adcId");
		simulateProvider();
		synchronized (this) {
			advanceByClock();
			Submission submission = submissions.get(requestKey);
			if (submission == null) {
				return Optional.empty();
			}
			for (int i = 0; i < submission.items.size(); i++) {
				if (submission.items.get(i).adcId().equals(adcId)) {
					return Optional.of(view(submission, i));
				}
			}
			return Optional.empty();
		}
	}

	/**
	 * Development shortcut: who owns the tokens is not checked, because a restart of the sandbox forgets what it minted.
	 */
	@Override
	public TransferView submitTransfer(List<TokenRef> tokens, WalletAddress from, WalletAddress to, String requestKey) {
		require(requestKey, "requestKey");
		Objects.requireNonNull(from, "from");
		Objects.requireNonNull(to, "to");
		if (requestKey.length() > MAX_KEY) {
			throw new IllegalArgumentException("requestKey is at most " + MAX_KEY + " characters");
		}
		if (tokens == null || tokens.isEmpty() || tokens.size() > MAX_ITEMS
				|| new HashSet<>(tokens).size() != tokens.size()) {
			throw new IllegalArgumentException("between 1 and " + MAX_ITEMS + " different tokens are required");
		}
		simulateProvider();
		synchronized (this) {
			advanceByClock();
			String fingerprint = hash("transfer", from.value() + ">" + to.value() + ":" + tokens);
			TransferSubmission existing = transfers.get(requestKey);
			if (existing != null) {
				if (!existing.fingerprint.equals(fingerprint)) {
					throw new IdempotencyConflictException("The request key was already used with other content");
				}
				return view(existing);
			}
			boolean refused = scenario.rejecting();
			TransferSubmission transfer = new TransferSubmission(requestKey, fingerprint, List.copyOf(tokens), from, to,
					scenario.requiredConfirmations(), refused, !refused && scenario.takeChainFailure(),
					!refused && scenario.takeStall());
			transfers.put(requestKey, transfer);
			if (scenario.takeAfterSubmitFailure()) {
				throw new BlockchainUnavailableException("The chain did not answer");
			}
			return view(transfer);
		}
	}

	@Override
	public Optional<TransferView> findTransfer(String requestKey) {
		require(requestKey, "requestKey");
		simulateProvider();
		synchronized (this) {
			advanceByClock();
			return Optional.ofNullable(transfers.get(requestKey)).map(this::view);
		}
	}

	/** Every transfer and burn, which the chain includes, drops and reports the same way. */
	private List<TransferSubmission> moves() {
		List<TransferSubmission> all = new ArrayList<>(transfers.values());
		all.addAll(burns.values());
		return all;
	}

	private void settleTransfers() {
		for (TransferSubmission transfer : moves()) {
			if (transfer.refused || transfer.failsOnChain || transfer.stalled) {
				continue;
			}
			ChainEventState now = null;
			String hash = null;
			long block = 0;
			int confirmations = 0;
			if (transfer.includedAt > 0) {
				confirmations = (int) (head - transfer.includedAt + 1);
				now = confirmations >= transfer.required ? ChainEventState.CONFIRMED : ChainEventState.CONFIRMING;
				hash = transfer.hash();
				block = transfer.includedAt;
			}
			else if (transfer.droppedHash != null && transfer.lastEmitted != null
					&& transfer.lastEmitted != ChainEventState.REVERTED) {
				now = ChainEventState.REVERTED;
				hash = transfer.droppedHash;
				block = transfer.droppedBlock;
			}
			if (now != null && (now != transfer.lastEmitted || !hash.equals(transfer.lastHash))) {
				for (int i = 0; i < transfer.tokens.size(); i++) {
					ChainEventType type = transfer.to == null ? ChainEventType.BURN : ChainEventType.TRANSFER;
					WalletAddress from = transfer.to == null ? transfer.owners.get(i) : transfer.from;
					log.add(new ObservedChainEvent(type, new TransactionHash(hash), block, i, transfer.tokens.get(i), from,
							transfer.to, confirmations, now));
				}
				transfer.lastEmitted = now;
				transfer.lastHash = hash;
				if (now == ChainEventState.CONFIRMED && transfer.confirmed == null && transfer.to != null) {
					transfer.confirmed = current(transfer);
				}
				if (now == ChainEventState.CONFIRMED && transfer.burned == null && transfer.to == null) {
					transfer.burned = burnView(transfer);
				}
			}
		}
	}

	private TransferView view(TransferSubmission transfer) {
		settle();
		return transfer.confirmed != null ? transfer.confirmed : current(transfer);
	}

	private TransferView current(TransferSubmission t) {
		if (t.refused || t.expired || t.includedAt > 0 && t.failsOnChain) {
			MintFailure failure = t.refused ? MintFailure.REJECTED
					: t.expired ? MintFailure.EXPIRED : MintFailure.CONTRACT_ERROR;
			return new TransferView(t.requestKey, MintState.FAILED, t.from, t.to, null, null, 0, t.required, failure);
		}
		if (t.includedAt == 0) {
			MintState state = t.droppedHash != null ? MintState.REVERTED : MintState.SUBMITTED;
			return new TransferView(t.requestKey, state, t.from, t.to, null, null, 0, t.required, null);
		}
		int confirmations = (int) (head - t.includedAt + 1);
		MintState state = confirmations >= t.required ? MintState.CONFIRMED : MintState.CONFIRMING;
		return new TransferView(t.requestKey, state, t.from, t.to, new TransactionHash(t.hash()), t.includedAt,
				confirmations, t.required, null);
	}

	/** Development shortcut: as for a transfer, who holds the tokens is not checked. */
	@Override
	public BurnView submitBurn(List<BurnItem> items, String requestKey) {
		require(requestKey, "requestKey");
		if (requestKey.length() > MAX_KEY) {
			throw new IllegalArgumentException("requestKey is at most " + MAX_KEY + " characters");
		}
		if (items == null || items.isEmpty() || items.size() > MAX_ITEMS
				|| items.stream().map(BurnItem::token).distinct().count() != items.size()) {
			throw new IllegalArgumentException("between 1 and " + MAX_ITEMS + " different tokens are required");
		}
		simulateProvider();
		synchronized (this) {
			advanceByClock();
			String fingerprint = hash("burn", items.toString());
			TransferSubmission existing = burns.get(requestKey);
			if (existing != null) {
				if (!existing.fingerprint.equals(fingerprint)) {
					throw new IdempotencyConflictException("The request key was already used with other content");
				}
				return currentBurn(existing);
			}
			boolean refused = scenario.rejecting();
			TransferSubmission burn = new TransferSubmission(requestKey, fingerprint,
					items.stream().map(BurnItem::token).toList(), null, null, scenario.requiredConfirmations(), refused,
					!refused && scenario.takeChainFailure(), !refused && scenario.takeStall());
			burn.owners = items.stream().map(BurnItem::owner).toList();
			burns.put(requestKey, burn);
			if (scenario.takeAfterSubmitFailure()) {
				throw new BlockchainUnavailableException("The chain did not answer");
			}
			return currentBurn(burn);
		}
	}

	@Override
	public Optional<BurnView> findBurn(String requestKey) {
		require(requestKey, "requestKey");
		simulateProvider();
		synchronized (this) {
			advanceByClock();
			return Optional.ofNullable(burns.get(requestKey)).map(this::currentBurn);
		}
	}

	private BurnView currentBurn(TransferSubmission burn) {
		settle();
		return burn.burned != null ? burn.burned : burnView(burn);
	}

	private BurnView burnView(TransferSubmission b) {
		if (b.refused || b.expired || b.includedAt > 0 && b.failsOnChain) {
			MintFailure failure = b.refused ? MintFailure.REJECTED
					: b.expired ? MintFailure.EXPIRED : MintFailure.CONTRACT_ERROR;
			return new BurnView(b.requestKey, MintState.FAILED, null, null, 0, b.required, failure);
		}
		if (b.includedAt == 0) {
			MintState state = b.droppedHash != null ? MintState.REVERTED : MintState.SUBMITTED;
			return new BurnView(b.requestKey, state, null, null, 0, b.required, null);
		}
		int confirmations = (int) (head - b.includedAt + 1);
		MintState state = confirmations >= b.required ? MintState.CONFIRMED : MintState.CONFIRMING;
		return new BurnView(b.requestKey, state, new TransactionHash(b.hash()), b.includedAt, confirmations, b.required,
				null);
	}

	@Override
	public ChainEventPage events(String cursor, int limit) {
		Objects.requireNonNull(cursor, "cursor");
		if (limit < 1 || limit > 500) {
			throw new IllegalArgumentException("limit must be between 1 and 500");
		}
		simulateProvider();
		synchronized (this) {
			advanceByClock();
			int from = position(cursor);
			int again = from == 0 ? 0 : Math.min(scenario.takeRedeliver(), from);
			int begin = from - again;
			int end = Math.min(log.size(), begin + limit);
			if (cursor.isEmpty() && log.isEmpty()) {
				return new ChainEventPage(List.of(), "");
			}
			List<ObservedChainEvent> page = new ArrayList<>(log.subList(Math.min(begin, end), end));
			if (scenario.reorderEvents()) {
				Collections.reverse(page);
			}
			return new ChainEventPage(page, "sbx:" + epoch + ":" + Math.max(end, from));
		}
	}

	// -- chain mechanics, all called holding the lock --

	private void advanceByClock() {
		Duration blockTime = scenario.blockTime();
		if (blockTime.isZero()) {
			return;
		}
		long due = Duration.between(start, clock.instant()).dividedBy(blockTime);
		while (head < due) {
			addBlock();
			settle();
		}
	}

	private void addBlock() {
		head++;
		for (Submission submission : submissions.values()) {
			if (!submission.refused && !submission.stalled && submission.includedAt == 0) {
				submission.includedAt = head;
			}
		}
		for (TransferSubmission transfer : moves()) {
			if (!transfer.refused && !transfer.stalled && transfer.includedAt == 0) {
				transfer.includedAt = head;
			}
		}
	}

	private int confirmations(Submission submission) {
		return submission.includedAt == 0 ? 0 : (int) (head - submission.includedAt + 1);
	}

	/** Appends an event for every mint whose observable state changed since the last event of that mint. */
	private void settle() {
		settleTransfers();
		for (Submission submission : submissions.values()) {
			if (submission.refused || submission.failsOnChain || submission.stalled) {
				continue;
			}
			for (int i = 0; i < submission.items.size(); i++) {
				ChainEventState now = null;
				String hash = null;
				long block = 0;
				int confirmations = 0;
				if (submission.includedAt > 0) {
					confirmations = confirmations(submission);
					now = confirmations >= submission.required ? ChainEventState.CONFIRMED : ChainEventState.CONFIRMING;
					hash = submission.hash();
					block = submission.includedAt;
				}
				else if (submission.droppedHash != null && submission.lastEmitted[i] != null
						&& submission.lastEmitted[i] != ChainEventState.REVERTED) {
					now = ChainEventState.REVERTED;
					hash = submission.droppedHash;
					block = submission.droppedBlock;
				}
				if (now != null && (now != submission.lastEmitted[i] || !hash.equals(submission.lastHash[i]))) {
					MintItem item = submission.items.get(i);
					log.add(new ObservedChainEvent(ChainEventType.MINT, new TransactionHash(hash), block, i,
							new TokenRef(CHAIN, CONTRACT, String.valueOf(submission.tokens[i])), null, item.wallet(),
							confirmations, now));
					submission.lastEmitted[i] = now;
					submission.lastHash[i] = hash;
					if (now == ChainEventState.CONFIRMED && submission.confirmed[i] == null) {
						submission.confirmed[i] = current(submission, i);
					}
				}
			}
		}
	}

	private List<MintView> views(Submission submission) {
		settle();
		List<MintView> views = new ArrayList<>();
		for (int i = 0; i < submission.items.size(); i++) {
			views.add(view(submission, i));
		}
		return views;
	}

	/** A mint that was CONFIRMED stays that way: the port's state machine has no way back from a final state. */
	private MintView view(Submission submission, int index) {
		MintView latched = submission.confirmed[index];
		return latched != null ? latched : current(submission, index);
	}

	private MintView current(Submission submission, int index) {
		UUID adc = submission.items.get(index).adcId();
		int required = submission.required;
		if (submission.refused) {
			return new MintView(adc, MintState.FAILED, null, null, null, null, 0, required, MintFailure.REJECTED);
		}
		if (submission.expired) {
			return new MintView(adc, MintState.FAILED, null, null, null, null, 0, required, MintFailure.EXPIRED);
		}
		if (submission.includedAt > 0 && submission.failsOnChain) {
			return new MintView(adc, MintState.FAILED, null, null, null, null, 0, required, MintFailure.CONTRACT_ERROR);
		}
		if (submission.includedAt == 0) {
			MintState state = submission.droppedHash != null ? MintState.REVERTED : MintState.SUBMITTED;
			return new MintView(adc, state, null, null, null, null, 0, required, null);
		}
		int confirmations = confirmations(submission);
		MintState state = confirmations >= required ? MintState.CONFIRMED : MintState.CONFIRMING;
		return new MintView(adc, state, new TransactionHash(submission.hash()),
				new TokenRef(CHAIN, CONTRACT, String.valueOf(submission.tokens[index])), submission.includedAt, index,
				confirmations, required, null);
	}

	private void simulateProvider() {
		Duration latency = scenario.latency();
		if (!latency.isZero()) {
			try {
				Thread.sleep(latency);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new BlockchainUnavailableException("The chain did not answer");
			}
		}
		if (scenario.takeTransientFailure()) {
			throw new BlockchainUnavailableException("The chain is unavailable");
		}
	}

	/** The position in the delivery log; a cursor from another run starts at the beginning. */
	private int position(String cursor) {
		if (cursor.isEmpty()) {
			return 0;
		}
		String[] parts = cursor.split(":");
		if (parts.length != 3 || !parts[0].equals("sbx")) {
			throw new IllegalArgumentException("not a cursor of this chain");
		}
		int position;
		try {
			position = Math.max(0, Integer.parseInt(parts[2]));
		}
		catch (NumberFormatException e) {
			throw new IllegalArgumentException("not a cursor of this chain");
		}
		return parts[1].equals(epoch) ? position : 0;
	}

	private static String fingerprint(List<MintItem> items) {
		StringBuilder content = new StringBuilder();
		for (MintItem item : items) {
			content.append(item.adcId()).append('|').append(item.wallet().value()).append('|')
					.append(item.issuanceHash().hex()).append('|').append(item.passportHash().hex()).append(';');
		}
		return hash("content", content.toString());
	}

	private static void require(String value, String name) {
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException(name + " is required");
		}
	}

	private static String hash(String purpose, String value) {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256")
					.digest(("collectb-sandbox-chain:" + purpose + ":" + value).getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	private static final class TransferSubmission {

		final String requestKey;
		final String fingerprint;
		final List<TokenRef> tokens;
		final WalletAddress from;
		final WalletAddress to;
		final int required;
		final boolean refused;
		final boolean failsOnChain;
		final boolean stalled;
		ChainEventState lastEmitted;
		String lastHash;
		TransferView confirmed;
		BurnView burned;
		List<WalletAddress> owners;
		long includedAt;
		int attempt;
		boolean expired;
		String droppedHash;
		long droppedBlock;

		TransferSubmission(String requestKey, String fingerprint, List<TokenRef> tokens, WalletAddress from,
				WalletAddress to, int required, boolean refused, boolean failsOnChain, boolean stalled) {
			this.requestKey = requestKey;
			this.fingerprint = fingerprint;
			this.tokens = tokens;
			this.from = from;
			this.to = to;
			this.required = required;
			this.refused = refused;
			this.failsOnChain = failsOnChain;
			this.stalled = stalled;
		}

		String hash() {
			return "0x" + SandboxChainProvider.hash("transfer-tx", requestKey + "#" + attempt);
		}
	}

	private static final class Submission {

		final String requestKey;
		final String fingerprint;
		final List<MintItem> items;
		final int required;
		final boolean refused;
		final boolean failsOnChain;
		final boolean stalled;
		final long[] tokens;
		final ChainEventState[] lastEmitted;
		final String[] lastHash;
		final MintView[] confirmed;
		long includedAt;
		int attempt;
		boolean expired;
		String droppedHash;
		long droppedBlock;

		Submission(String requestKey, String fingerprint, List<MintItem> items, int required, boolean refused,
				boolean failsOnChain, boolean stalled) {
			this.requestKey = requestKey;
			this.fingerprint = fingerprint;
			this.items = List.copyOf(items);
			this.required = required;
			this.refused = refused;
			this.failsOnChain = failsOnChain;
			this.stalled = stalled;
			this.tokens = new long[items.size()];
			this.lastEmitted = new ChainEventState[items.size()];
			this.lastHash = new String[items.size()];
			this.confirmed = new MintView[items.size()];
		}

		String hash() {
			return "0x" + SandboxChainProvider.hash("tx", requestKey + "#" + attempt);
		}
	}
}
