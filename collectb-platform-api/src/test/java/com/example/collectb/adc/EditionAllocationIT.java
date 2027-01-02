package com.example.collectb.adc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.entity.Adc;
import com.example.collectb.adc.model.IssuanceStatus;
import com.example.collectb.adc.model.MintStatus;
import com.example.collectb.adc.repository.AdcRepository;
import com.example.collectb.adc.service.EditionAllocationService;
import com.example.collectb.adc.service.EditionNotProvisionedException;
import com.example.collectb.adc.service.EditionSoldOutException;

/**
 * A-04: serial allocation under concurrency (decision D-01). Many threads race for a small edition and exactly the
 * capacity is issued, with unique serials; plus the release, confirm, retry and provisioning rules.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class EditionAllocationIT {

	private static final int THREADS = 40;

	@Autowired
	private EditionAllocationService allocation;

	@Autowired
	private AdcRepository adcRepository;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private TransactionTemplate tx;

	private UUID templateId;
	private UUID brandId;
	private UUID collectorId;

	@BeforeEach
	void setUp() throws Exception {
		var row = jdbc.queryForMap("""
				SELECT t.template_id, c.brand_id FROM collectible_template t
				JOIN collection c ON c.collection_id = t.collection_id ORDER BY t.template_id LIMIT 1
				""");
		templateId = (UUID) row.get("template_id");
		brandId = (UUID) row.get("brand_id");
		String email = "adc-alloc-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Adc Alloc", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isCreated());
		collectorId = jdbc.queryForObject("""
				SELECT c.collector_id FROM collector c JOIN platform_user u ON u.user_id = c.user_id WHERE u.email = ?
				""", UUID.class, email);
		cleanUp();
	}

	@AfterEach
	void cleanUp() {
		jdbc.update("UPDATE edition_serial SET adc_id = NULL, status = 'FREE' WHERE template_id = ?", templateId);
		jdbc.update("DELETE FROM edition_serial WHERE template_id = ?", templateId);
		jdbc.update("DELETE FROM edition_counter WHERE template_id = ?", templateId);
		jdbc.update("DELETE FROM adc WHERE template_id = ?", templateId);
	}

	/** As direct issuance does; an open edition has no highest serial. */
	private long claim(UUID template) {
		return jdbc.queryForList("SELECT 1 FROM edition_counter WHERE template_id = ? AND max_serial IS NULL", template)
				.isEmpty() ? allocation.claimHighest(template) : allocation.tryClaim(template).orElseThrow();
	}

	/** One issuance step as A-12 will do it: claim, create the pending ADC, attach. Returns the serial. */
	private long issueOne() {
		return tx.execute(s -> {
			long serial = claim(templateId);
			UUID adcId = adcRepository.saveAndFlush(Adc.pending(templateId, brandId, collectorId, serial)).getAdcId();
			allocation.attach(templateId, serial, adcId);
			return serial;
		});
	}

	/** Packs claim the lowest serial and direct issuance the highest, so they meet in the middle. */
	@Test
	void claimsFromBothEndsAtOnceGiveEachSerialOnce() throws Exception {
		for (boolean pool : new boolean[] { true, false }) {
			cleanUp();
			if (pool) {
				allocation.provisionEdition(templateId, 11);
			}
			else {
				allocation.provisionCounter(templateId, 11L);
			}
			ExecutorService threads = Executors.newFixedThreadPool(8);
			CountDownLatch start = new CountDownLatch(1);
			List<Future<List<Long>>> running = new ArrayList<>();
			for (int i = 0; i < 8; i++) {
				boolean top = i % 2 == 0;
				running.add(threads.submit(() -> {
					start.await();
					List<Long> mine = new ArrayList<>();
					// until nothing is left: while others hold the last free rows, a claim may find none for a moment
					while (!allocation.templatesWithFreeSerial(List.of(templateId)).isEmpty()) {
						try {
							mine.add(issueFrom(top));
						}
						catch (EditionSoldOutException | java.util.NoSuchElementException e) {
							Thread.sleep(5);
						}
					}
					return mine;
				}));
			}
			start.countDown();
			List<Long> serials = new ArrayList<>();
			for (Future<List<Long>> one : running) {
				serials.addAll(one.get(60, java.util.concurrent.TimeUnit.SECONDS));
			}
			threads.shutdown();
			assertThat(serials).as(pool ? "pool" : "counter").containsExactlyInAnyOrder(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L,
					10L, 11L);
		}
	}

	private long issueFrom(boolean top) {
		return tx.execute(s -> {
			long serial = top ? allocation.claimHighest(templateId) : allocation.tryClaim(templateId).orElseThrow();
			UUID adcId = adcRepository.saveAndFlush(Adc.pending(templateId, brandId, collectorId, serial)).getAdcId();
			allocation.attach(templateId, serial, adcId);
			return serial;
		});
	}

	private record Outcome(List<Long> serials, int soldOut, List<Throwable> unexpected) {
	}

	private Outcome race(int attempts) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(THREADS);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<Long>> futures = new ArrayList<>();
		for (int i = 0; i < attempts; i++) {
			Callable<Long> task = () -> {
				start.await();
				return issueOne();
			};
			futures.add(pool.submit(task));
		}
		start.countDown();
		List<Long> serials = new ArrayList<>();
		List<Throwable> unexpected = new ArrayList<>();
		int soldOut = 0;
		for (Future<Long> f : futures) {
			try {
				serials.add(f.get());
			}
			catch (java.util.concurrent.ExecutionException e) {
				if (e.getCause() instanceof EditionSoldOutException) {
					soldOut++;
				}
				else {
					unexpected.add(e.getCause());
				}
			}
		}
		pool.shutdown();
		return new Outcome(serials, soldOut, unexpected);
	}

	private String poolStatus(long serial) {
		return jdbc.queryForObject("SELECT status FROM edition_serial WHERE template_id = ? AND serial = ?", String.class,
				templateId, serial);
	}

	private UUID adcOf(long serial) {
		return jdbc.queryForObject("SELECT adc_id FROM adc WHERE template_id = ? AND serial = ? AND issuance_status <> 'CANCELLED'",
				UUID.class, templateId, serial);
	}

	@Test
	void manyThreadsRacingForAPoolEditionIssueExactlyItsCapacityWithUniqueSerials() throws Exception {
		int capacity = 10;
		allocation.provisionEdition(templateId, capacity);

		Outcome outcome = race(THREADS);

		assertThat(outcome.unexpected()).isEmpty();
		assertThat(outcome.serials()).hasSize(capacity).doesNotHaveDuplicates();
		assertThat(Set.copyOf(outcome.serials())).isEqualTo(java.util.stream.LongStream.rangeClosed(1, capacity)
				.boxed().collect(Collectors.toSet()));
		assertThat(outcome.soldOut()).isEqualTo(THREADS - capacity);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM adc WHERE template_id = ?", Integer.class, templateId))
				.isEqualTo(capacity);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM edition_serial WHERE template_id = ? AND status = 'RESERVED'",
				Integer.class, templateId)).isEqualTo(capacity);
	}

	@Test
	void manyThreadsRacingForACounterEditionIssueExactlyItsCapWithUniqueSerials() throws Exception {
		int cap = 10;
		allocation.provisionCounter(templateId, (long) cap);

		Outcome outcome = race(THREADS);

		assertThat(outcome.unexpected()).isEmpty();
		assertThat(outcome.serials()).hasSize(cap).doesNotHaveDuplicates();
		assertThat(outcome.soldOut()).isEqualTo(THREADS - cap);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM adc WHERE template_id = ?", Integer.class, templateId))
				.isEqualTo(cap);
	}

	@Test
	void anOpenEditionNeverSellsOut() {
		allocation.provisionCounter(templateId, null);

		assertThat(List.of(issueOne(), issueOne(), issueOne())).containsExactly(1L, 2L, 3L);
	}

	@Test
	void aCancelledIssuanceReturnsItsSerialAndTheNextIssuanceReusesIt() {
		allocation.provisionEdition(templateId, 1);
		long serial = issueOne();
		assertThatThrownBy(this::issueOne).isInstanceOf(EditionSoldOutException.class);

		tx.executeWithoutResult(s -> {
			Adc adc = adcRepository.findById(adcOf(serial)).orElseThrow();
			adc.transitionIssuance(IssuanceStatus.CANCELLED, null);
			allocation.release(adc.getAdcId());
		});
		assertThat(poolStatus(serial)).isEqualTo("FREE");

		assertThat(issueOne()).isEqualTo(serial);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM adc WHERE template_id = ? AND serial = ?", Integer.class,
				templateId, serial)).isEqualTo(2);
	}

	@Test
	void aConfirmedSerialIsNeverReusedEvenIfReleaseIsCalled() {
		allocation.provisionEdition(templateId, 1);
		long serial = issueOne();
		UUID adcId = adcOf(serial);

		tx.executeWithoutResult(s -> {
			Adc adc = adcRepository.findById(adcId).orElseThrow();
			adc.transitionMint(MintStatus.SUBMITTED);
			adc.transitionMint(MintStatus.CONFIRMED);
			adc.transitionIssuance(IssuanceStatus.ISSUED, null);
			allocation.confirm(adcId);
		});
		tx.executeWithoutResult(s -> allocation.release(adcId));

		assertThat(poolStatus(serial)).isEqualTo("CONFIRMED");
		assertThatThrownBy(this::issueOne).isInstanceOf(EditionSoldOutException.class);
	}

	@Test
	void aFailedIssuanceKeepsItsSerialForARetry() {
		allocation.provisionEdition(templateId, 1);
		long serial = issueOne();
		tx.executeWithoutResult(s -> adcRepository.findById(adcOf(serial)).orElseThrow()
				.transitionIssuance(IssuanceStatus.ISSUANCE_FAILED, "provider error"));

		assertThat(poolStatus(serial)).isEqualTo("RESERVED");
		assertThatThrownBy(this::issueOne).isInstanceOf(EditionSoldOutException.class);
	}

	@Test
	void aRolledBackIssuanceLeavesTheSerialFree() {
		allocation.provisionEdition(templateId, 1);

		assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
			long serial = claim(templateId);
			UUID adcId = adcRepository.saveAndFlush(Adc.pending(templateId, brandId, collectorId, serial)).getAdcId();
			allocation.attach(templateId, serial, adcId);
			throw new IllegalStateException("boom");
		})).isInstanceOf(IllegalStateException.class);

		assertThat(poolStatus(1)).isEqualTo("FREE");
		assertThat(issueOne()).isEqualTo(1L);
	}

	@Test
	void provisioningIsIdempotentAndNeverResetsReservedSerials() {
		allocation.provisionEdition(templateId, 3);
		long serial = issueOne();

		allocation.provisionEdition(templateId, 3);

		assertThat(jdbc.queryForObject("SELECT count(*) FROM edition_serial WHERE template_id = ?", Integer.class,
				templateId)).isEqualTo(3);
		assertThat(poolStatus(serial)).isEqualTo("RESERVED");
	}

	@Test
	void anEditionAboveThePoolThresholdUsesTheCounterWithItsSizeAsTheCap() {
		allocation.provisionEdition(templateId, 100_001);

		assertThat(jdbc.queryForObject("SELECT count(*) FROM edition_serial WHERE template_id = ?", Integer.class,
				templateId)).isZero();
		assertThat(jdbc.queryForObject("SELECT max_serial FROM edition_counter WHERE template_id = ?", Long.class,
				templateId)).isEqualTo(100_001L);
		assertThat(issueOne()).isEqualTo(100_001L);
		assertThat(issueOne()).isEqualTo(100_000L);
	}

	@Test
	void aTemplateWithNothingProvisionedCannotIssue() {
		assertThatThrownBy(this::issueOne).isInstanceOf(EditionNotProvisionedException.class);
		assertThatThrownBy(() -> allocation.provisionEdition(templateId, 0)).isInstanceOf(IllegalArgumentException.class);
	}
}
