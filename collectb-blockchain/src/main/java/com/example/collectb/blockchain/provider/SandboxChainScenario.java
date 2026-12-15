package com.example.collectb.blockchain.provider;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * What the sandbox chain should do, for development and tests. Thread-safe; values can change while it runs. The chain
 * has blocks: with a block time of zero it only moves when {@link SandboxChainProvider#mine} is called (fully
 * deterministic, for tests), otherwise it adds a block every block time.
 */
public final class SandboxChainScenario {

	private volatile int requiredConfirmations = 3;
	private volatile Duration blockTime = Duration.ZERO;
	private volatile Duration latency = Duration.ZERO;
	private volatile boolean rejecting;
	private volatile boolean reorderEvents;
	private volatile long firstTokenNumber = 1;
	private final AtomicInteger transientFailures = new AtomicInteger();
	private final AtomicInteger chainFailures = new AtomicInteger();
	private final AtomicInteger redeliver = new AtomicInteger();
	private final AtomicInteger afterSubmitFailures = new AtomicInteger();
	private final AtomicInteger stalls = new AtomicInteger();

	/** N of decision D-03: confirmations before a mint is final. At least 1; the sandbox default is 3. */
	public SandboxChainScenario requiredConfirmations(int value) {
		if (value < 1) {
			throw new IllegalArgumentException("at least one confirmation is required");
		}
		this.requiredConfirmations = value;
		return this;
	}

	/** Zero: blocks only when mined by hand. Otherwise one block per this duration. */
	public SandboxChainScenario blockTime(Duration value) {
		this.blockTime = nonNegative(value);
		return this;
	}

	/** How long every call takes, to simulate a slow provider. */
	public SandboxChainScenario latency(Duration value) {
		this.latency = nonNegative(value);
		return this;
	}

	/** The next {@code count} calls fail as unavailable, then calls work again. */
	public SandboxChainScenario failNext(int count) {
		this.transientFailures.set(Math.max(0, count));
		return this;
	}

	/** While true every submission is refused (REJECTED views). */
	public SandboxChainScenario rejecting(boolean value) {
		this.rejecting = value;
		return this;
	}

	/** The next {@code count} submitted transactions are included on-chain but fail there (CONTRACT_ERROR). */
	public SandboxChainScenario failOnChainNext(int count) {
		this.chainFailures.set(Math.max(0, count));
		return this;
	}

	/** The next {@code count} submissions are accepted by the chain, but the call then fails as unavailable (outcome unknown): the retry with the same key must find them. */
	public SandboxChainScenario failAfterSubmitNext(int count) {
		this.afterSubmitFailures.set(Math.max(0, count));
		return this;
	}

	/** The next {@code count} submissions are never included in a block, until {@link SandboxChainProvider#expireStalled}. */
	public SandboxChainScenario stallNext(int count) {
		this.stalls.set(Math.max(0, count));
		return this;
	}

	/** The number the first token gets (default 1); a restarted sandbox can start where the last run could not have reached. */
	public SandboxChainScenario firstTokenNumber(long value) {
		if (value < 0) {
			throw new IllegalArgumentException("token numbers are not negative");
		}
		this.firstTokenNumber = value;
		return this;
	}

	/** While true each page of events is delivered in reverse order. */
	public SandboxChainScenario reorderEvents(boolean value) {
		this.reorderEvents = value;
		return this;
	}

	/** The next page of events starts {@code count} events earlier than its cursor, delivering those again. */
	public SandboxChainScenario redeliverNext(int count) {
		this.redeliver.set(Math.max(0, count));
		return this;
	}

	public SandboxChainScenario reset() {
		return requiredConfirmations(3).blockTime(Duration.ZERO).latency(Duration.ZERO).failNext(0).rejecting(false)
				.failOnChainNext(0).reorderEvents(false).redeliverNext(0).failAfterSubmitNext(0).stallNext(0);
	}

	int requiredConfirmations() {
		return requiredConfirmations;
	}

	Duration blockTime() {
		return blockTime;
	}

	Duration latency() {
		return latency;
	}

	boolean rejecting() {
		return rejecting;
	}

	boolean reorderEvents() {
		return reorderEvents;
	}

	long firstTokenNumber() {
		return firstTokenNumber;
	}

	boolean takeAfterSubmitFailure() {
		return afterSubmitFailures.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0;
	}

	boolean takeStall() {
		return stalls.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0;
	}

	boolean takeTransientFailure() {
		return transientFailures.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0;
	}

	boolean takeChainFailure() {
		return chainFailures.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0;
	}

	int takeRedeliver() {
		return redeliver.getAndSet(0);
	}

	private static Duration nonNegative(Duration value) {
		if (value == null || value.isNegative()) {
			throw new IllegalArgumentException("duration must be zero or more");
		}
		return value;
	}
}
