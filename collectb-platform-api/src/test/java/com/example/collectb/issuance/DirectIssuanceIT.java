package com.example.collectb.issuance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.model.IssuanceStatus;
import com.example.collectb.adc.service.BrandNotActiveException;
import com.example.collectb.adc.service.DirectIssuanceService;
import com.example.collectb.adc.service.DirectIssuanceService.Result;
import com.example.collectb.adc.service.EditionAllocationService;
import com.example.collectb.adc.service.EditionSoldOutException;
import com.example.collectb.adc.service.IdempotencyKeyConflictException;
import com.example.collectb.adc.service.IssuanceConflictException;
import com.example.collectb.adc.service.IssuanceNotFoundException;
import com.example.collectb.adc.service.RecipientIneligibleException;
import com.example.collectb.adc.service.RecipientNotFoundException;
import com.example.collectb.adc.service.TemplateNotIssuableException;
import com.example.collectb.blockchain.provider.ChainProvider;
import com.example.collectb.blockchain.provider.SandboxChainProvider;
import com.example.collectb.blockchain.provider.SandboxChainScenario;
import com.example.collectb.blockchain.service.BlockchainPort;
import com.example.collectb.collector.service.CollectorEligibilityPolicy;
import com.example.collectb.custody.service.CustodyException;
import com.example.collectb.custody.service.CustodyPort;
import com.example.collectb.outbox.model.CorrelationId;
import com.example.collectb.pack.PackFixtures;

/** A-12: a brand issues one card to a collector; it is issued only when the chain has confirmed it. */
@SpringBootTest(properties = { "collectb.issuance.enabled=true", "collectb.issuance.interval=PT24H",
		"collectb.pack-mint.enabled=false", "collectb.pack-transfer.enabled=false",
		"collectb.blockchain.sandbox.block-time=PT0S", "collectb.catalog.allow-development-mfa-bypass=false" })
@Import(PostgresTestcontainerConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class DirectIssuanceIT {

	private static final String[] ISSUER_KEYS = { "ADC:ISSUE", "ADC:READ", "ADC:CANCEL" };

	@Autowired
	private IssuanceCommandService commands;
	@Autowired
	private IssuanceOrchestrator orchestrator;
	@Autowired
	private DirectIssuanceService issuances;
	@Autowired
	private EditionAllocationService editions;
	@Autowired
	private CustodyPort custody;
	@Autowired
	private BlockchainPort blockchain;
	@Autowired
	private CollectorEligibilityPolicy eligibility;
	@Autowired
	private IssuanceEvents events;
	@Autowired
	private PlatformTransactionManager transactions;
	@Autowired
	private ChainProvider chain;
	@Autowired
	private SandboxChainScenario scenario;
	@Autowired
	private JdbcTemplate jdbc;

	private PackFixtures fixtures;
	private UUID brand;
	private UUID collection;
	private UUID template;
	private UUID collector;
	private Authentication issuer;

	@BeforeEach
	void aBrandWithATemplateAndACollector() {
		scenario.reset();
		fixtures = new PackFixtures(jdbc, editions);
		brand = fixtures.brand();
		collection = fixtures.collection(brand, "PUBLISHED");
		template = fixtures.template(collection, "PUBLISHED", 3);
		collector = collector();
		issuer = caller("BRAND_ISSUER", brand, now(), ISSUER_KEYS);
	}

	/** So that no run of a later test meets the attempts this one left open. */
	@AfterEach
	void closeWhatIsOpen() {
		jdbc.update("UPDATE issuance_mint SET mint_status = 'CANCELLED' WHERE mint_status IN ('PENDING', 'SUBMITTING', 'SUBMITTED')");
	}

	// ---- from the request to the issued card ----

	@Test
	void aCardIsIssuedOnlyWhenTheChainHasConfirmedIt() {
		Result accepted = issue("k");
		UUID card = accepted.issuance().adcId();
		assertThat(accepted.changed()).isTrue();
		assertThat(accepted.issuance().status()).isEqualTo(IssuanceStatus.PENDING_ISSUANCE);
		assertThat(state(card)).isEqualTo("PENDING_ISSUANCE NOT_SUBMITTED");
		assertThat(serial(card)).isEqualTo("3 RESERVED");
		assertThat(owners(card)).containsExactly(collector);
		assertThat(count("registry_entry", card)).isOne();
		assertThat(count("digital_passport", card)).isOne();
		assertThat(tokens(card)).isZero();

		orchestrator.runOnce();
		assertThat(attempt(card, 1)).isEqualTo("SUBMITTED");
		mine(1);
		orchestrator.runOnce();
		assertThat(state(card)).as("one confirmation is not enough").isEqualTo("PENDING_ISSUANCE SUBMITTED");
		assertThat(events(card)).containsExactly("adc.issuance-requested");

		finish();
		assertThat(state(card)).isEqualTo("ISSUED CONFIRMED");
		assertThat(attempt(card, 1)).isEqualTo("CONFIRMED");
		assertThat(serial(card)).isEqualTo("3 CONFIRMED");
		assertThat(tokens(card)).isOne();
		assertThat(events(card)).containsExactly("adc.issuance-requested", "adc.issued");
		finish();
		assertThat(events(card)).as("nothing more happens").hasSize(2);
		assertThatThrownBy(() -> commands.cancel(brand, card, issuer)).isInstanceOf(IssuanceConflictException.class);
		assertThatThrownBy(() -> commands.retry(brand, card, 1, issuer)).isInstanceOf(IssuanceConflictException.class);
	}

	@Test
	void aMintThatFailedOnTheChainIsTriedAgainOnlyWhenAsked() {
		scenario.failOnChainNext(1);
		UUID card = issue("k").issuance().adcId();
		finish();
		assertThat(state(card)).isEqualTo("ISSUANCE_FAILED FAILED");
		assertThat(failure(card, 1)).isEqualTo("FAILED_ON_CHAIN");
		assertThat(serial(card)).as("kept for a retry").isEqualTo("3 RESERVED");
		finish();
		assertThat(attempts(card)).as("no attempt by itself").isOne();

		Result retried = commands.retry(brand, card, 1, issuer);
		assertThat(retried.changed()).isTrue();
		assertThat(retried.issuance().attempt()).isEqualTo(2);
		assertThat(commands.retry(brand, card, 1, issuer).changed()).as("a repeat starts no third").isFalse();
		assertThatThrownBy(() -> commands.retry(brand, card, 0, issuer)).isInstanceOf(IssuanceConflictException.class);
		finish();

		assertThat(state(card)).isEqualTo("ISSUED CONFIRMED");
		assertThat(serial(card)).isEqualTo("3 CONFIRMED");
		assertThat(attempts(card)).isEqualTo(2);
		assertThat(jdbc.queryForObject("SELECT count(DISTINCT (issuance_hash, passport_hash)) FROM blockchain_token "
				+ "WHERE adc_id = ?", Integer.class, card)).as("both mints sent the same hashes").isOne();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM blockchain_token WHERE adc_id = ? AND mint_state <> 'FAILED'",
				Integer.class, card)).isOne();
		assertThat(events(card)).containsExactly("adc.issuance-requested", "adc.issuance-failed", "adc.issuance-retried",
				"adc.issued");
	}

	@Test
	void anIssuanceIsCancelledBeforeItIsSentAndItsSerialIsUsedAgain() {
		UUID card = issue("k").issuance().adcId();

		assertThat(commands.cancel(brand, card, issuer).changed()).isTrue();
		assertThat(commands.cancel(brand, card, issuer).changed()).as("a repeat does nothing").isFalse();

		assertCancelled(card);
		assertThat(attempt(card, 1)).isEqualTo("CANCELLED");
		assertThat(events(card)).containsExactly("adc.issuance-requested", "adc.issuance-cancelled");
		finish();
		assertThat(tokens(card)).isZero();
		assertThatThrownBy(() -> commands.retry(brand, card, 1, issuer)).isInstanceOf(IssuanceConflictException.class);
		assertThat(issue("k2").issuance().serial()).isEqualTo(3);
		assertThat(issue("k").issuance().adcId()).as("the old key still names the cancelled card").isEqualTo(card);
	}

	@Test
	void aFailedIssuanceIsCancelledAndItsSerialIsUsedAgain() {
		scenario.failOnChainNext(1);
		UUID card = issue("k").issuance().adcId();
		finish();

		commands.cancel(brand, card, issuer);

		assertCancelled(card);
		assertThat(attempt(card, 1)).as("what happened stays").isEqualTo("FAILED");
		UUID next = issue("k2").issuance().adcId();
		finish();
		assertThat(state(next)).isEqualTo("ISSUED CONFIRMED");
		assertThat(serial(next)).isEqualTo("3 CONFIRMED");
	}

	@Test
	void anIssuanceOnItsWayIsNotCancelled() {
		UUID card = issue("k").issuance().adcId();
		orchestrator.runOnce();

		assertThatThrownBy(() -> commands.cancel(brand, card, issuer)).isInstanceOf(IssuanceConflictException.class);

		assertThat(state(card)).isEqualTo("PENDING_ISSUANCE SUBMITTED");
		assertThat(events(card)).containsExactly("adc.issuance-requested");
	}

	@Test
	void aRefusedMintFailsTheIssuance() {
		scenario.rejecting(true);
		UUID card = issue("k").issuance().adcId();
		finish();
		assertThat(state(card)).isEqualTo("ISSUANCE_FAILED FAILED");
		assertThat(failure(card, 1)).isEqualTo("REFUSED");

		scenario.rejecting(false);
		commands.retry(brand, card, 1, issuer);
		finish();
		assertThat(state(card)).isEqualTo("ISSUED CONFIRMED");
	}

	// ---- what stops half way ----

	@Test
	void aRunThatStoppedBeforeSendingIsFinishedByTheNext() {
		UUID card = issue("k").issuance().adcId();
		tx().executeWithoutResult(s -> issuances.prepare(card, 1));
		assertThat(attempt(card, 1)).isEqualTo("SUBMITTING");

		finish();

		assertThat(state(card)).isEqualTo("ISSUED CONFIRMED");
		assertThat(tokens(card)).isOne();
	}

	@Test
	void anAnswerThatGotLostLeadsToOneToken() {
		scenario.failAfterSubmitNext(1);
		UUID card = issue("k").issuance().adcId();
		orchestrator.runOnce();
		assertThat(attempt(card, 1)).as("not known to have arrived").isEqualTo("SUBMITTING");
		assertThatThrownBy(() -> commands.cancel(brand, card, issuer)).isInstanceOf(IssuanceConflictException.class);

		finish();

		assertThat(state(card)).isEqualTo("ISSUED CONFIRMED");
		assertThat(tokens(card)).isOne();
	}

	@Test
	void anOutageOfTheChainOrCustodyOnlyDelays() {
		CustodyPort down = Mockito.mock(CustodyPort.class, call -> {
			throw new CustodyException("down") {
			};
		});
		UUID card = issue("k").issuance().adcId();
		orchestrator(down, Duration.ofHours(1)).runOnce();
		assertThat(state(card)).isEqualTo("PENDING_ISSUANCE NOT_SUBMITTED");

		scenario.failNext(1);
		orchestrator.runOnce();
		assertThat(state(card)).isEqualTo("PENDING_ISSUANCE SUBMITTED");
		finish();
		assertThat(state(card)).isEqualTo("ISSUED CONFIRMED");
	}

	@Test
	void nothingIsSentForACollectorWhoIsSuspended() {
		UUID card = issue("k").issuance().adcId();
		suspend("SUSPENDED");
		orchestrator.runOnce();
		assertThat(state(card)).as("waits").isEqualTo("PENDING_ISSUANCE NOT_SUBMITTED");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM custody_account WHERE collector_id = ?", Integer.class,
				collector)).isZero();

		suspend("ACTIVE");
		finish();
		assertThat(state(card)).isEqualTo("ISSUED CONFIRMED");
	}

	@Test
	void aCollectorSuspendedJustBeforeSendingFailsTheIssuanceWithProofThatNoTokenAppears() {
		UUID card = issue("k").issuance().adcId();
		tx().executeWithoutResult(s -> issuances.prepare(card, 1));
		suspend("SUSPENDED");

		orchestrator.runOnce();

		assertThat(state(card)).isEqualTo("ISSUANCE_FAILED FAILED");
		assertThat(failure(card, 1)).isEqualTo("RECIPIENT_UNAVAILABLE");
		assertThat(blockchain.isMintKeyFenced("adc-mint:" + card)).isTrue();
		assertThatThrownBy(() -> commands.retry(brand, card, 1, issuer)).isInstanceOf(RecipientIneligibleException.class);
		suspend("ACTIVE");
		commands.retry(brand, card, 1, issuer);
		finish();
		assertThat(state(card)).isEqualTo("ISSUED CONFIRMED");
	}

	@Test
	void aRunThatStoppedAfterTheFenceIsFinishedByTheNext() {
		UUID card = issue("k").issuance().adcId();
		tx().executeWithoutResult(s -> issuances.prepare(card, 1));
		assertThat(blockchain.fenceMintKey("adc-mint:" + card, List.of(card))).isTrue();

		orchestrator.runOnce();

		assertThat(failure(card, 1)).isEqualTo("NOT_SENT");
	}

	@Test
	void aLateAnswerForASettledAttemptChangesNothing() {
		scenario.failOnChainNext(1);
		UUID card = issue("k").issuance().adcId();
		finish();

		assertThat(lateConfirmation(card)).isEmpty();
		commands.retry(brand, card, 1, issuer);
		assertThat(lateConfirmation(card)).isEmpty();

		assertThat(state(card)).isEqualTo("PENDING_ISSUANCE FAILED");
	}

	@Test
	void anIssuanceThatDoesNotMoveRaisesOneAlert(CapturedOutput output) {
		UUID card = issue("k").issuance().adcId();
		suspend("SUSPENDED");
		jdbc.update("UPDATE issuance_mint SET progressed_at = now() - interval '2 hours' WHERE adc_id = ?", card);

		orchestrator.runOnce();
		orchestrator.runOnce();

		assertThat(output.getAll().split("issuance_stuck adc_id=" + card, -1)).hasSize(2);
		suspend("ACTIVE");
		finish();
		assertThat(state(card)).as("it is still worked on").isEqualTo("ISSUED CONFIRMED");
	}

	@Test
	void aMintThatArrivedIsFollowedToItsEndAlthoughTheCollectorWasSuspended() {
		scenario.failAfterSubmitNext(1);
		UUID card = issue("k").issuance().adcId();
		orchestrator.runOnce();
		suspend("SUSPENDED");

		finish();

		assertThat(state(card)).isEqualTo("ISSUED CONFIRMED");
		assertThat(tokens(card)).isOne();
		assertThat(blockchain.isMintKeyFenced("adc-mint:" + card)).isFalse();
	}

	@Test
	void twoRunsAtOnceIssueOneCardOnce() throws Exception {
		UUID card = issue("k").issuance().adcId();
		for (int i = 0; i < 6; i++) {
			together(2, n -> orchestrator.runOnce());
			mine(1);
		}

		assertThat(state(card)).isEqualTo("ISSUED CONFIRMED");
		assertThat(tokens(card)).isOne();
		assertThat(events(card)).containsExactly("adc.issuance-requested", "adc.issued");
	}

	// ---- serials ----

	/** With one order for both, a skipped number would tell the brand which template a sealed pack drew (PK-04). */
	@Test
	void theSerialsOfDirectCardsDoNotDependOnWhatPacksDrew() {
		for (UUID drawnFrom : List.of(fixtures.template(collection, "PUBLISHED", 5), counterTemplate(5))) {
			template = drawnFrom;
			assertThat(issue("a" + drawnFrom).issuance().serial()).isEqualTo(5);
			assertThat(packDraws()).isEqualTo(1);
			assertThat(issue("b" + drawnFrom).issuance().serial()).isEqualTo(4);
			assertThat(packDraws()).isEqualTo(2);
			assertThat(issue("c" + drawnFrom).issuance().serial()).isEqualTo(3);
			assertThatThrownBy(() -> issue("d" + drawnFrom)).isInstanceOf(EditionSoldOutException.class);
			assertThat(tx().execute(s -> editions.tryClaim(template)).isPresent()).isFalse();
		}
	}

	@Test
	void aCancelledCardOfALargeEditionLeavesAGap() {
		template = counterTemplate(5);
		UUID card = issue("k").issuance().adcId();
		commands.cancel(brand, card, issuer);
		assertThat(state(card)).isEqualTo("CANCELLED NOT_SUBMITTED");

		assertThat(issue("k2").issuance().serial()).isEqualTo(4);
	}

	// ---- repeated and simultaneous requests ----

	@Test
	void theSameKeyGivesTheSameCard() {
		Result first = issue("k");
		jdbc.update("UPDATE collectible_template SET publish_status = 'RETIRED' WHERE template_id = ?", template);

		Result again = issue("k");

		assertThat(again.changed()).isFalse();
		assertThat(again.issuance()).isEqualTo(first.issuance());
		assertThat(cards()).isOne();
		assertThat(events(first.issuance().adcId())).hasSize(1);
		assertThatThrownBy(() -> issue("k2")).isInstanceOf(TemplateNotIssuableException.class);
		assertThatThrownBy(() -> commands.issue(brand, template, collector(), "k", issuer))
				.isInstanceOf(IdempotencyKeyConflictException.class);
	}

	@Test
	void theSameKeyAtOnceGivesOneCard() throws Exception {
		List<Object> results = together(4, i -> issue("k"));

		assertThat(results).allMatch(Result.class::isInstance);
		assertThat(results.stream().filter(r -> ((Result) r).changed())).hasSize(1);
		assertThat(results.stream().map(r -> ((Result) r).issuance().adcId()).distinct()).hasSize(1);
		assertThat(cards()).isOne();
		assertThat(jdbc.queryForObject("SELECT count(*) FROM edition_serial WHERE template_id = ? AND status <> 'FREE'",
				Integer.class, template)).isOne();
		assertThat(events(((Result) results.get(0)).issuance().adcId())).hasSize(1);
	}

	@Test
	void theLastSerialGoesToOneOfTwo() throws Exception {
		template = fixtures.template(collection, "PUBLISHED", 1);

		List<Object> results = together(2, i -> issue("k" + i));

		assertThat(results.stream().filter(Result.class::isInstance)).hasSize(1);
		assertThat(results.stream().filter(EditionSoldOutException.class::isInstance)).hasSize(1);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM issuance_request WHERE brand_id = ?", Integer.class, brand))
				.as("the refused request leaves nothing, so its key can be used again").isOne();
	}

	@Test
	void cancellingWhileItIsBeingPreparedDoesOnlyOneOfThem() throws Exception {
		for (int i = 0; i < 5; i++) {
			template = fixtures.template(collection, "PUBLISHED", 1);
			UUID card = issue("race" + i).issuance().adcId();
			List<Object> results = together(2, n -> n == 0 ? commands.cancel(brand, card, issuer)
					: tx().execute(s -> issuances.prepare(card, 1)));
			boolean cancelled = results.get(0) instanceof Result;
			assertThat(results.get(1)).isEqualTo(!cancelled);
			assertThat(state(card)).isEqualTo(cancelled ? "CANCELLED NOT_SUBMITTED" : "PENDING_ISSUANCE SUBMITTED");
		}
	}

	@Test
	void retryingAtOnceStartsOneAttempt() throws Exception {
		scenario.failOnChainNext(1);
		UUID card = issue("k").issuance().adcId();
		finish();

		List<Object> results = together(3, i -> commands.retry(brand, card, 1, issuer));

		assertThat(results.stream().filter(r -> r instanceof Result result && result.changed())).hasSize(1);
		assertThat(attempts(card)).isEqualTo(2);
	}

	// ---- who may, and what is refused ----

	@Test
	void onlyAnIssuerOfTheBrandWithAFreshSecondFactorIssues() {
		UUID otherBrand = fixtures.brand();
		for (Authentication refused : List.of(caller("BRAND_ISSUER", otherBrand, now(), ISSUER_KEYS),
				caller("BRAND_ADMIN", brand, now(), "ADC:READ", "ADC:CANCEL"),
				caller("BRAND_ISSUER", brand, now() - 3600, ISSUER_KEYS),
				caller("BRAND_ISSUER", brand, null, ISSUER_KEYS))) {
			assertThatThrownBy(() -> commands.issue(brand, template, collector, "k", refused))
					.isInstanceOf(AccessDeniedException.class);
		}
		assertThat(cards()).isZero();

		// naming the own brand with a template of another one
		Authentication other = caller("BRAND_ISSUER", otherBrand, now(), ISSUER_KEYS);
		assertThatThrownBy(() -> commands.issue(otherBrand, template, collector, "k", other))
				.isInstanceOfSatisfying(TemplateNotIssuableException.class,
						e -> assertThat(e.getReason()).isEqualTo(TemplateNotIssuableException.Reason.NOT_FOUND));

		UUID card = issue("k").issuance().adcId();
		assertThatThrownBy(() -> commands.cancel(brand, card, other)).isInstanceOf(AccessDeniedException.class);
		assertThatThrownBy(() -> commands.retry(brand, card, 1, other)).isInstanceOf(AccessDeniedException.class);
		// naming the own brand with a card of another one
		assertThatThrownBy(() -> commands.cancel(otherBrand, card, other)).isInstanceOf(IssuanceNotFoundException.class);
		assertThatThrownBy(() -> commands.retry(otherBrand, card, 1, other)).isInstanceOf(IssuanceNotFoundException.class);
		commands.cancel(brand, card, caller("BRAND_ADMIN", brand, now(), "ADC:READ", "ADC:CANCEL"));
		assertCancelled(card);
	}

	@Test
	void aSuspendedBrandFinishesWhatWasAcceptedAndStartsNothingNew() {
		scenario.failOnChainNext(1);
		UUID failed = issue("k0").issuance().adcId();
		finish();
		UUID accepted = issue("k1").issuance().adcId();
		jdbc.update("UPDATE brand SET license_status = 'SUSPENDED' WHERE brand_id = ?", brand);

		assertThatThrownBy(() -> issue("k2")).isInstanceOf(BrandNotActiveException.class);
		assertThatThrownBy(() -> commands.retry(brand, failed, 1, issuer)).isInstanceOf(BrandNotActiveException.class);
		commands.cancel(brand, failed, issuer);
		assertCancelled(failed);
		finish();
		assertThat(state(accepted)).isEqualTo("ISSUED CONFIRMED");
	}

	@Test
	void aCollectorWhoMayNotReceiveACardGetsNone() {
		assertThatThrownBy(() -> commands.issue(brand, template, UUID.randomUUID(), "k", issuer))
				.isInstanceOf(RecipientNotFoundException.class);
		suspend("SUSPENDED");
		assertThatThrownBy(() -> issue("k")).isInstanceOf(RecipientIneligibleException.class);

		suspend("ACTIVE");
		assertThat(issue("k").changed()).as("the refused key can be used").isTrue();
	}

	/** Its brand would otherwise learn which cards a sealed pack holds, or take one out of it (PK-04). */
	@Test
	void aCardThatWasNotIssuedDirectlyIsNotFound() {
		UUID card = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO adc (adc_id, template_id, brand_id, initial_collector_id, serial, issuance_status, mint_status,
					asset_status, version, created_at, updated_at)
				VALUES (?, ?, ?, ?, 3, 'PENDING_ISSUANCE', 'NOT_SUBMITTED', 'ACTIVE', 0, now(), now())
				""", card, template, brand, collector);

		for (UUID id : List.of(card, UUID.randomUUID())) {
			assertThatThrownBy(() -> commands.cancel(brand, id, issuer)).isInstanceOf(IssuanceNotFoundException.class);
			assertThatThrownBy(() -> commands.retry(brand, id, 1, issuer)).isInstanceOf(IssuanceNotFoundException.class);
		}
		assertThat(state(card)).isEqualTo("PENDING_ISSUANCE NOT_SUBMITTED");
	}

	// ---- what is told and recorded ----

	@Test
	void eachEventHasExactlyItsFields() {
		scenario.failOnChainNext(1);
		UUID card = issue("k").issuance().adcId();
		finish();
		MDC.put(CorrelationId.MDC_KEY, UUID.randomUUID().toString()); // as each web request has one
		try {
			commands.retry(brand, card, 1, issuer);
		}
		finally {
			MDC.remove(CorrelationId.MDC_KEY);
		}
		finish();
		UUID second = issue("k2").issuance().adcId();
		commands.cancel(brand, second, issuer);

		String whole = "adcId,brandId,collectorId,templateId";
		assertThat(fields(card)).containsExactly("adc.issuance-requested " + whole,
				"adc.issuance-failed adcId,attempt,brandId,reasonCode", "adc.issuance-retried adcId,attempt,brandId",
				"adc.issued " + whole);
		assertThat(fields(second)).containsExactly("adc.issuance-requested " + whole, "adc.issuance-cancelled " + whole);
		assertThat(jdbc.queryForObject("""
				SELECT payload ->> 'reasonCode' FROM outbox_event WHERE aggregate_id = ? AND event_type = 'adc.issuance-failed'
				""", String.class, card)).isEqualTo("FAILED_ON_CHAIN");
		assertThat(jdbc.queryForObject("""
				SELECT count(DISTINCT correlation_id) FROM outbox_event
				WHERE aggregate_id = ? AND event_type IN ('adc.issuance-retried', 'adc.issued')
				""", Integer.class, card)).as("the outcome carries the id of the request it answers").isOne();
	}

	@Test
	void whoAskedForWhatIsInTheAuditLog() {
		scenario.failOnChainNext(1);
		UUID card = issue("k").issuance().adcId();
		issue("k");
		finish();
		commands.retry(brand, card, 1, issuer);
		commands.cancel(brand, card, issuer);

		List<Map<String, Object>> entries = jdbc.queryForList("""
				SELECT action, actor_id, brand_id, state_before::text AS before, state_after::text AS after FROM audit_event
				WHERE object_type = 'ADC' AND object_id = ? ORDER BY occurred_at
				""", card.toString());
		assertThat(entries).extracting(e -> e.get("action")).containsExactly("ADC_ISSUANCE_REQUESTED",
				"ADC_ISSUANCE_RETRIED", "ADC_ISSUANCE_CANCELLED");
		assertThat(entries).allSatisfy(e -> {
			assertThat(e.get("actor_id")).isEqualTo(((JwtAuthenticationToken) issuer).getToken().getClaimAsString("user_id"));
			assertThat(e.get("brand_id")).isEqualTo(brand);
		});
		assertThat(entries.get(0).get("before")).isNull();
		assertThat((String) entries.get(0).get("after")).contains(template.toString(), collector.toString());
		assertThat((String) entries.get(1).get("before")).contains("ISSUANCE_FAILED");
		assertThat((String) entries.get(2).get("after")).contains("CANCELLED");
	}

	// ---- helpers ----

	private Result issue(String key) {
		return commands.issue(brand, template, collector, key, issuer);
	}

	private void finish() {
		for (int i = 0; i < 6; i++) {
			orchestrator.runOnce();
			mine(1);
		}
	}

	private void mine(int blocks) {
		((SandboxChainProvider) chain).mine(blocks);
	}

	private IssuanceOrchestrator orchestrator(CustodyPort port, Duration stuckAfter) {
		return new IssuanceOrchestrator(issuances, port, blockchain, eligibility, events, transactions, stuckAfter);
	}

	/** A template whose serials come from a counter, as for a large edition. */
	private UUID counterTemplate(long size) {
		UUID id = fixtures.template(collection, "PUBLISHED", 1);
		jdbc.update("DELETE FROM edition_serial WHERE template_id = ?", id);
		editions.provisionCounter(id, size);
		return id;
	}

	/** Takes a serial as a pack does and keeps it. */
	private long packDraws() {
		return tx().execute(s -> {
			long serial = editions.tryClaim(template).orElseThrow();
			jdbc.update("DELETE FROM edition_serial WHERE template_id = ? AND serial = ?", template, serial);
			return serial;
		});
	}

	private TransactionTemplate tx() {
		return new TransactionTemplate(transactions);
	}

	private Optional<DirectIssuanceService.Issuance> lateConfirmation(UUID card) {
		return tx().execute(s -> issuances.confirm(card, 1));
	}

	private interface Call {
		Object run(int index) throws Exception;
	}

	/** What each call returned or threw. */
	private static List<Object> together(int count, Call call) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(count);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<Object>> running = new ArrayList<>();
		for (int i = 0; i < count; i++) {
			int index = i;
			Callable<Object> task = () -> {
				start.await();
				try {
					return call.run(index);
				}
				catch (RuntimeException e) {
					return e;
				}
			};
			running.add(pool.submit(task));
		}
		start.countDown();
		List<Object> results = new ArrayList<>();
		for (Future<Object> one : running) {
			results.add(one.get(60, TimeUnit.SECONDS));
		}
		pool.shutdown();
		return results;
	}

	private void assertCancelled(UUID card) {
		assertThat(state(card)).startsWith("CANCELLED");
		assertThat(owners(card)).isEmpty();
		assertThat(jdbc.queryForList("SELECT serial FROM edition_serial WHERE adc_id = ?", card)).isEmpty();
		assertThat(jdbc.queryForObject("SELECT registration_status FROM registry_entry WHERE adc_id = ?", String.class, card))
				.isEqualTo("REVOKED");
		assertThat(jdbc.queryForObject("SELECT authenticity_status FROM digital_passport WHERE adc_id = ?", String.class,
				card)).isEqualTo("REVOKED");
	}

	private String state(UUID card) {
		return jdbc.queryForObject("SELECT issuance_status || ' ' || mint_status FROM adc WHERE adc_id = ?", String.class,
				card);
	}

	private String serial(UUID card) {
		return jdbc.queryForObject("SELECT serial || ' ' || status FROM edition_serial WHERE adc_id = ?", String.class,
				card);
	}

	private String attempt(UUID card, int number) {
		return jdbc.queryForObject("SELECT mint_status FROM issuance_mint WHERE adc_id = ? AND attempt = ?", String.class,
				card, number);
	}

	private String failure(UUID card, int number) {
		return jdbc.queryForObject("SELECT failure_code FROM issuance_mint WHERE adc_id = ? AND attempt = ?",
				String.class, card, number);
	}

	private int attempts(UUID card) {
		return count("issuance_mint", card);
	}

	private int tokens(UUID card) {
		return count("blockchain_token", card);
	}

	private int count(String table, UUID card) {
		return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE adc_id = ?", Integer.class, card);
	}

	private int cards() {
		return jdbc.queryForObject("SELECT count(*) FROM adc WHERE brand_id = ?", Integer.class, brand);
	}

	private List<UUID> owners(UUID card) {
		return jdbc.queryForList("SELECT collector_id FROM ownership_record WHERE adc_id = ? AND valid_to IS NULL",
				UUID.class, card);
	}

	private List<String> events(UUID card) {
		return jdbc.queryForList("SELECT event_type FROM outbox_event WHERE aggregate_id = ? ORDER BY created_at",
				String.class, card);
	}

	private List<String> fields(UUID card) {
		return jdbc.queryForList("""
				SELECT event_type || ' ' || (SELECT string_agg(k, ',' ORDER BY k COLLATE "C") FROM jsonb_object_keys(payload) k)
				FROM outbox_event WHERE aggregate_id = ? ORDER BY created_at
				""", String.class, card);
	}

	private void suspend(String status) {
		jdbc.update("UPDATE collector SET account_status = ? WHERE collector_id = ?", status, collector);
	}

	private UUID collector() {
		UUID id = UUID.randomUUID();
		jdbc.update("""
				INSERT INTO collector (collector_id, user_id, display_name, account_status, birth_date, age_confirmed_at, country, region)
				VALUES (?, ?, 'Receiver', 'ACTIVE', DATE '1990-01-01', now(), 'US', 'NY')
				""", id, fixtures.user());
		return id;
	}

	private Authentication caller(String role, UUID brandId, Long verifiedAt, String... permissions) {
		var jwt = Jwt.withTokenValue("t").header("alg", "none").claim("user_id", fixtures.user().toString())
				.claim("scopes", List.of(Map.of("role", role, "scope_type", "BRAND", "scope_id", brandId.toString())))
				.claim("auth_strength", verifiedAt == null ? "pwd" : "mfa_pwd");
		if (verifiedAt != null) {
			jwt.claim("mfa_at", verifiedAt);
		}
		return new JwtAuthenticationToken(jwt.build(), Arrays.stream(permissions).map(SimpleGrantedAuthority::new).toList());
	}

	private static long now() {
		return Instant.now().getEpochSecond();
	}
}
