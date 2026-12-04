package com.example.collectb.adc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.entity.Adc;
import com.example.collectb.adc.entity.IssuanceRequest;
import com.example.collectb.adc.model.IssuanceRequestStatus;
import com.example.collectb.adc.repository.AdcRepository;
import com.example.collectb.adc.repository.IssuanceRequestRepository;
import com.example.collectb.adc.service.IdempotencyKeyConflictException;
import com.example.collectb.adc.service.IssuanceRequestService;

/** A-05: an issuance request is recorded once per (brand, actor, idempotency key); a retry returns it, a changed payload is rejected. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class IssuanceRequestIT {

	@Autowired
	private IssuanceRequestService service;

	@Autowired
	private IssuanceRequestRepository repository;

	@Autowired
	private AdcRepository adcRepository;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private TransactionTemplate tx;

	private UUID brandId;
	private UUID templateId;
	private UUID collectorId;
	private UUID otherCollectorId;
	private UUID userId;
	private UUID otherUserId;

	private UUID registerCollector(String prefix) throws Exception {
		String email = prefix + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Issuance Req", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isCreated());
		return jdbc.queryForObject("SELECT collector_id FROM collector c JOIN platform_user u ON u.user_id = c.user_id WHERE u.email = ?",
				UUID.class, email);
	}

	@BeforeEach
	void setUp() throws Exception {
		var row = jdbc.queryForMap("""
				SELECT t.template_id, c.brand_id FROM collectible_template t
				JOIN collection c ON c.collection_id = t.collection_id ORDER BY t.template_id LIMIT 1
				""");
		templateId = (UUID) row.get("template_id");
		brandId = (UUID) row.get("brand_id");
		collectorId = registerCollector("ireq-a-");
		otherCollectorId = registerCollector("ireq-b-");
		userId = jdbc.queryForObject("SELECT user_id FROM collector WHERE collector_id = ?", UUID.class, collectorId);
		otherUserId = jdbc.queryForObject("SELECT user_id FROM collector WHERE collector_id = ?", UUID.class,
				otherCollectorId);
	}

	@AfterEach
	void cleanUp() {
		jdbc.update("DELETE FROM issuance_request WHERE brand_id = ? AND requested_by_user_id IN (?, ?)", brandId, userId,
				otherUserId);
		jdbc.update("DELETE FROM adc WHERE template_id = ? AND serial >= 3000000", templateId);
	}

	@Test
	void theSameKeyAndPayloadReturnsTheSameRequest() {
		var first = service.register(brandId, userId, "key-1", templateId, collectorId);
		var second = service.register(brandId, userId, "key-1", templateId, collectorId);

		assertThat(first.replay()).isFalse();
		assertThat(second.replay()).isTrue();
		assertThat(second.request().getRequestId()).isEqualTo(first.request().getRequestId());
		assertThat(second.request().getStatus()).isEqualTo(IssuanceRequestStatus.RECEIVED);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM issuance_request WHERE brand_id = ? AND requested_by_user_id = ?",
				Integer.class, brandId, userId)).isEqualTo(1);
	}

	@Test
	void theSameKeyWithADifferentPayloadIsRejectedAndChangesNothing() {
		var first = service.register(brandId, userId, "key-2", templateId, collectorId);

		assertThatThrownBy(() -> service.register(brandId, userId, "key-2", templateId, otherCollectorId))
				.isInstanceOf(IdempotencyKeyConflictException.class);

		var again = service.register(brandId, userId, "key-2", templateId, collectorId);
		assertThat(again.request().getRequestId()).isEqualTo(first.request().getRequestId());
		assertThat(again.request().getCollectorId()).isEqualTo(collectorId);
	}

	@Test
	void theKeyIsScopedToTheActor() {
		var mine = service.register(brandId, userId, "shared-key", templateId, collectorId);
		var theirs = service.register(brandId, otherUserId, "shared-key", templateId, otherCollectorId);

		assertThat(theirs.replay()).isFalse();
		assertThat(theirs.request().getRequestId()).isNotEqualTo(mine.request().getRequestId());
	}

	@Test
	void concurrentRetriesOfTheSameKeyCreateOneRequest() throws Exception {
		int threads = 20;
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<IssuanceRequestService.Registration>> futures = new ArrayList<>();
		for (int i = 0; i < threads; i++) {
			futures.add(pool.submit(() -> {
				start.await();
				return service.register(brandId, userId, "race-key", templateId, collectorId);
			}));
		}
		start.countDown();
		List<UUID> ids = new ArrayList<>();
		int created = 0;
		for (var f : futures) {
			var registration = f.get();
			ids.add(registration.request().getRequestId());
			if (!registration.replay()) {
				created++;
			}
		}
		pool.shutdown();

		assertThat(created).isEqualTo(1);
		assertThat(ids).containsOnly(ids.get(0));
		assertThat(jdbc.queryForObject("SELECT count(*) FROM issuance_request WHERE brand_id = ? AND requested_by_user_id = ?",
				Integer.class, brandId, userId)).isEqualTo(1);
	}

	@Test
	void blankOrOverlongKeysAreRejected() {
		for (String key : new String[] { null, "", "   ", "k".repeat(101) }) {
			assertThatThrownBy(() -> service.register(brandId, userId, key, templateId, collectorId))
					.isInstanceOf(IllegalArgumentException.class);
		}
		assertThat(service.register(brandId, userId, " padded ", templateId, collectorId).request().getIdempotencyKey())
				.isEqualTo("padded");
	}

	@Test
	void aRequestRecordsItsOutcomeOnceAndTheDatabaseKeepsStatusAndAdcInStep() {
		UUID acceptedId = service.register(brandId, userId, "outcome-1", templateId, collectorId).request().getRequestId();
		UUID rejectedId = service.register(brandId, userId, "outcome-2", templateId, collectorId).request().getRequestId();
		UUID adcId = adcRepository.saveAndFlush(Adc.pending(templateId, brandId, collectorId, 3_000_001L)).getAdcId();

		tx.executeWithoutResult(s -> repository.findById(acceptedId).orElseThrow().accept(adcId));
		tx.executeWithoutResult(s -> repository.findById(rejectedId).orElseThrow().reject("template is not published"));

		IssuanceRequest accepted = repository.findById(acceptedId).orElseThrow();
		assertThat(accepted.getStatus()).isEqualTo(IssuanceRequestStatus.ACCEPTED);
		assertThat(accepted.getAdcId()).isEqualTo(adcId);
		IssuanceRequest rejected = repository.findById(rejectedId).orElseThrow();
		assertThat(rejected.getStatus()).isEqualTo(IssuanceRequestStatus.REJECTED);
		assertThat(rejected.getFailureReason()).isEqualTo("template is not published");
		assertThatThrownBy(() -> tx.executeWithoutResult(s -> repository.findById(acceptedId).orElseThrow().reject("x")))
				.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> jdbc.update("UPDATE issuance_request SET status = 'ACCEPTED' WHERE request_id = ?", rejectedId))
				.isInstanceOf(DataIntegrityViolationException.class);
	}
}
