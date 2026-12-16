package com.example.collectb.commerce.mock;

import java.util.Optional;
import com.example.collectb.commerce.model.AttemptStatus;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.example.collectb.commerce.model.PaymentEventType;
import com.example.collectb.commerce.service.AuthorizeCommand;
import com.example.collectb.commerce.service.InvalidProviderEventException;
import com.example.collectb.commerce.service.PaymentEvent;
import com.example.collectb.commerce.service.PaymentOperation;
import com.example.collectb.commerce.service.PaymentPort;
import com.example.collectb.commerce.service.PaymentSubmission;
import com.example.collectb.commerce.service.RawProviderEvent;

/**
 * A pretend provider for development and tests: no money moves. Events are queued, not pushed; whoever drives it
 * collects them with {@link #drainEvents()}. Its state and signing key live only as long as the process.
 */
@Component
@ConditionalOnProperty(name = "collectb.commerce.payment.provider", havingValue = "mock")
public class MockPaymentProvider implements PaymentPort {

	private static final String NAME = "mock";

	private final byte[] key = new byte[32];
	private final Map<UUID, MockScenario> scenarios = new HashMap<>();
	private final Map<String, PaymentSubmission> submissions = new HashMap<>();
	private final Map<UUID, RawProviderEvent> overtaken = new HashMap<>();
	private final List<RawProviderEvent> ready = new ArrayList<>();
	private final List<RawProviderEvent> delayed = new ArrayList<>();
	private final Map<String, PaymentState> states = new HashMap<>();
	private final List<Runnable> unconfirmed = new ArrayList<>();
	private final Map<String, Instant> changed = new HashMap<>();
	private final Map<String, UUID> references = new HashMap<>();

	public MockPaymentProvider() {
		new SecureRandom().nextBytes(key);
	}

	/** Chooses how the payment of one attempt behaves; the default is {@link MockScenario#SUCCESS}. */
	public synchronized void script(UUID attemptId, MockScenario scenario) {
		scenarios.put(attemptId, scenario);
	}

	public synchronized List<RawProviderEvent> drainEvents() {
		List<RawProviderEvent> drained = List.copyOf(ready);
		ready.clear();
		return drained;
	}

	/** Forgets every payment, so a test sees only its own. */
	public synchronized void reset() {
		scenarios.clear();
		submissions.clear();
		overtaken.clear();
		ready.clear();
		delayed.clear();
		states.clear();
		unconfirmed.clear();
		changed.clear();
		references.clear();
	}

	/** Lets delayed confirmations arrive. */
	public synchronized void release() {
		unconfirmed.forEach(Runnable::run);
		unconfirmed.clear();
		ready.addAll(delayed);
		delayed.clear();
	}

	@Override
	public String providerName() {
		return NAME;
	}

	@Override
	public synchronized PaymentSubmission authorize(AuthorizeCommand command) {
		PaymentEventType type = scenario(command.attemptId()) == MockScenario.FAILURE ? PaymentEventType.FAILED
				: PaymentEventType.AUTHORIZED;
		String reference = "mock_" + command.attemptId();
		states.putIfAbsent(reference, new PaymentState(AttemptStatus.CREATED, command.orderId(),
				command.amountMinor(), command.currency()));
		references.put(reference, command.attemptId());
		changed.put(reference, Instant.now());
		return submit(command.idempotencyKey(), command.attemptId(), reference, type, command.amountMinor(),
				command.currency());
	}

	@Override
	public synchronized Optional<PaymentState> lookup(String providerRef) {
		return Optional.ofNullable(states.get(providerRef));
	}

	@Override
	public synchronized List<ProviderRecord> records(Instant updatedSince) {
		return states.entrySet().stream()
				.filter(entry -> !changed.get(entry.getKey()).isBefore(updatedSince))
				.map(entry -> new ProviderRecord(entry.getKey(), references.get(entry.getKey()), entry.getValue()))
				.toList();
	}

	@Override
	public synchronized PaymentSubmission capture(PaymentOperation operation) {
		return submit(operation, PaymentEventType.CAPTURED);
	}

	@Override
	public synchronized PaymentSubmission voidAuthorization(PaymentOperation operation) {
		return submit(operation, PaymentEventType.VOIDED);
	}

	@Override
	public synchronized PaymentSubmission refund(PaymentOperation operation) {
		return submit(operation, PaymentEventType.REFUNDED);
	}

	@Override
	public PaymentEvent verifyAndParse(RawProviderEvent event) {
		if (event.body() == null || event.signature() == null || !MessageDigest.isEqual(
				sign(event.body()).getBytes(StandardCharsets.UTF_8), event.signature().getBytes(StandardCharsets.UTF_8))) {
			throw new InvalidProviderEventException("Bad signature");
		}
		String[] fields = event.body().split("\\|");
		return new PaymentEvent(NAME, fields[0], fields[1], UUID.fromString(fields[2]),
				PaymentEventType.valueOf(fields[3]), Long.parseLong(fields[4]), fields[5]);
	}

	/** A signed event with any content, for exercising cases the scenarios do not produce. */
	public RawProviderEvent forge(String eventId, UUID attemptId, PaymentEventType type, long amountMinor,
			String currency) {
		String body = String.join("|", eventId, "mock_" + attemptId, attemptId.toString(), type.name(),
				Long.toString(amountMinor), currency);
		return new RawProviderEvent(body, sign(body));
	}

	private PaymentSubmission submit(PaymentOperation op, PaymentEventType type) {
		return submit(op.idempotencyKey(), op.attemptId(), op.providerRef(), type, op.amountMinor(), op.currency());
	}

	private PaymentSubmission submit(String idempotencyKey, UUID attemptId, String providerRef, PaymentEventType type,
			long amountMinor, String currency) {
		PaymentSubmission earlier = submissions.get(idempotencyKey);
		if (earlier != null) {
			return earlier;
		}
		PaymentSubmission submission = new PaymentSubmission(providerRef, null);
		submissions.put(idempotencyKey, submission);
		Runnable confirm = () -> states.computeIfPresent(providerRef, (ref, state) -> {
			changed.put(ref, Instant.now());
			return new PaymentState(AttemptStatus.valueOf(type.name()), state.orderId(), state.amountMinor(),
					state.currency());
		});
		if (scenario(attemptId) == MockScenario.DELAYED) {
			unconfirmed.add(confirm);
		}
		else {
			confirm.run();
		}
		RawProviderEvent event = forge(UUID.randomUUID().toString(), attemptId, type, amountMinor, currency);
		switch (scenario(attemptId)) {
			case DELAYED -> delayed.add(event);
			case DUPLICATE -> ready.addAll(List.of(event, event));
			case OUT_OF_ORDER -> {
				if (type == PaymentEventType.AUTHORIZED) {
					overtaken.put(attemptId, event);
				}
				else {
					ready.add(event);
					RawProviderEvent held = overtaken.remove(attemptId);
					if (held != null) {
						ready.add(held);
					}
				}
			}
			case SUCCESS, FAILURE -> ready.add(event);
		}
		return submission;
	}

	private MockScenario scenario(UUID attemptId) {
		return scenarios.getOrDefault(attemptId, MockScenario.SUCCESS);
	}

	private String sign(String body) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(key, "HmacSHA256"));
			return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}
}
