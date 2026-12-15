package com.example.collectb.custody.provider;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * What the sandbox provider should do wrong, for development and tests. Thread-safe; the values can be changed while
 * the sandbox runs.
 */
public final class SandboxScenario {

	private volatile Duration confirmAfter = Duration.ZERO;
	private volatile Duration latency = Duration.ZERO;
	private volatile boolean rejecting;
	private final AtomicInteger transientFailures = new AtomicInteger();

	/** How long a new wallet stays CREATED before the sandbox reports it ACTIVE (zero: at once). */
	public SandboxScenario confirmAfter(Duration value) {
		this.confirmAfter = nonNegative(value);
		return this;
	}

	/** How long every call takes, to simulate a slow provider. */
	public SandboxScenario latency(Duration value) {
		this.latency = nonNegative(value);
		return this;
	}

	/** The next {@code count} calls fail as unavailable, then calls work again. */
	public SandboxScenario failNext(int count) {
		this.transientFailures.set(Math.max(0, count));
		return this;
	}

	/** While true every call is refused for good. */
	public SandboxScenario rejecting(boolean value) {
		this.rejecting = value;
		return this;
	}

	public SandboxScenario reset() {
		return confirmAfter(Duration.ZERO).latency(Duration.ZERO).failNext(0).rejecting(false);
	}

	Duration confirmAfter() {
		return confirmAfter;
	}

	Duration latency() {
		return latency;
	}

	boolean rejecting() {
		return rejecting;
	}

	/** Consumes one injected transient failure, if any is left. */
	boolean takeTransientFailure() {
		return transientFailures.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0;
	}

	private static Duration nonNegative(Duration value) {
		if (value == null || value.isNegative()) {
			throw new IllegalArgumentException("duration must be zero or more");
		}
		return value;
	}
}
