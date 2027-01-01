package com.example.collectb.adc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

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
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.example.collectb.OwnerJdbc;
import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.entity.Adc;
import com.example.collectb.adc.repository.AdcRepository;
import com.example.collectb.adc.service.DigitalPassportService;
import com.example.collectb.adc.service.DigitalPassportService.Version;
import com.jayway.jsonpath.JsonPath;

/** A-10: a passport changes only by a new version, and no version ever changes. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class DigitalPassportIT {

	private static final AtomicLong NEXT_SERIAL = new AtomicLong(7_000_000L);
	private static final String ISSUANCE = "0123456789abcdef".repeat(4);

	@Autowired
	private DigitalPassportService passports;
	@Autowired
	private AdcRepository adcs;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private TransactionTemplate tx;
	@Autowired
	private RequestMappingHandlerMapping requestMappingHandlerMapping;

	private UUID templateId;
	private UUID adcId;

	@BeforeEach
	void setUp() throws Exception {
		Map<String, Object> row = jdbc.queryForMap("""
				SELECT t.template_id, c.brand_id FROM collectible_template t
				JOIN collection c ON c.collection_id = t.collection_id ORDER BY t.template_id LIMIT 1
				""");
		templateId = (UUID) row.get("template_id");
		String email = "passport-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Passport", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isCreated());
		UUID collectorId = jdbc.queryForObject("""
				SELECT c.collector_id FROM collector c JOIN platform_user u ON u.user_id = c.user_id WHERE u.email = ?
				""", UUID.class, email);
		adcId = adcs.saveAndFlush(Adc.pending(templateId, (UUID) row.get("brand_id"), collectorId,
				NEXT_SERIAL.getAndIncrement())).getAdcId();
	}

	@AfterEach
	void cleanUp() {
		jdbc.update("DELETE FROM adc WHERE adc_id = ?", adcId);
	}

	private String create(String issuanceHash) {
		return tx.execute(status -> passports.createInitial(adcId, issuanceHash));
	}

	private void revoke() {
		tx.executeWithoutResult(status -> passports.revoke(adcId));
	}

	private static String sha256(String text) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
				.digest(text.getBytes(StandardCharsets.UTF_8)));
	}

	@Test
	void theFirstVersionIsMadeOnceAndSaysNothingAboutTheCard() throws Exception {
		String hash = create(ISSUANCE);

		assertThat(create(ISSUANCE)).isEqualTo(hash);
		Version first = passports.versions(adcId).get(0);
		assertThat(passports.versions(adcId)).hasSize(1);
		assertThat(hash).isEqualTo(first.snapshotHash()).isEqualTo(sha256(first.snapshot()));
		assertThat(first.snapshotUri()).isEqualTo("urn:collectb:passport:" + first.passportId() + ":1");
		// the exact text: a new field needs a thought about sealed packs, and a new schema version
		String createdAt = JsonPath.read(first.snapshot(), "$.createdAt");
		assertThat(first.snapshot()).isEqualTo("{\"adcId\":\"" + adcId + "\",\"authenticityStatus\":\"VERIFIED\","
				+ "\"canonicalization\":\"RFC8785\",\"changeReason\":\"INITIAL_ISSUANCE\",\"createdAt\":\"" + createdAt
				+ "\",\"hashAlgorithm\":\"SHA-256\",\"issuanceHash\":\"" + ISSUANCE + "\",\"passportId\":\""
				+ first.passportId() + "\",\"previousVersionHash\":null,\"schemaVersion\":1,\"status\":\"ACTIVE\","
				+ "\"versionNumber\":1}");
		assertThatThrownBy(() -> create("f".repeat(64))).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void aChangeMakesANewVersionWithANewHashAndLeavesTheOldOne() throws Exception {
		create(ISSUANCE);
		Version before = passports.versions(adcId).get(0);

		revoke();
		revoke();

		List<Version> versions = passports.versions(adcId);
		assertThat(versions).hasSize(2);
		assertThat(versions.get(0)).isEqualTo(before);
		Version second = versions.get(1);
		assertThat(second.snapshotHash()).isEqualTo(sha256(second.snapshot())).isNotEqualTo(before.snapshotHash());
		assertThat(JsonPath.<String>read(second.snapshot(), "$.previousVersionHash")).isEqualTo(before.snapshotHash());
		assertThat(JsonPath.<String>read(second.snapshot(), "$.issuanceHash")).isEqualTo(ISSUANCE);
		assertThat(JsonPath.<String>read(second.snapshot(), "$.authenticityStatus")).isEqualTo("REVOKED");
		assertThat(jdbc.queryForMap("""
				SELECT current_version, authenticity_status, passport_status FROM digital_passport WHERE adc_id = ?
				""", adcId)).isEqualTo(Map.of("current_version", 2, "authenticity_status", "REVOKED",
						"passport_status", "ARCHIVED"));
	}

	@Test
	void changesAtOnceMakeOneVersion() throws Exception {
		create(ISSUANCE);
		CountDownLatch start = new CountDownLatch(1);
		try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
			List<Future<?>> calls = IntStream.range(0, 4).<Future<?>>mapToObj(i -> pool.submit(() -> {
				start.await();
				revoke();
				return null;
			})).toList();
			start.countDown();
			for (Future<?> call : calls) {
				call.get(60, TimeUnit.SECONDS);
			}
		}
		assertThat(passports.versions(adcId)).hasSize(2);
	}

	@Test
	void aCardWithoutAPassportHasNothingToRevoke() {
		revoke();
		assertThat(passports.versions(adcId)).isEmpty();
		assertThatThrownBy(() -> passports.revoke(adcId)).isInstanceOf(IllegalTransactionStateException.class);
	}

	@Test
	void theDatabaseRefusesToChangeAVersionOrThePassportWithoutOne() {
		create(ISSUANCE);
		String version = " WHERE passport_id = (SELECT passport_id FROM digital_passport WHERE adc_id = '" + adcId + "')";
		String passport = " WHERE adc_id = '" + adcId + "'";
		for (String statement : List.of("UPDATE digital_passport_version SET change_reason = 'RECOVERY'" + version,
				"DELETE FROM digital_passport_version" + version, "TRUNCATE digital_passport_version CASCADE",
				"UPDATE digital_passport SET authenticity_status = 'REVOKED'" + passport,
				"UPDATE digital_passport SET current_version = 3" + passport,
				"DELETE FROM digital_passport" + passport, "TRUNCATE digital_passport CASCADE")) {
			assertThatThrownBy(() -> OwnerJdbc.of(jdbc).execute(statement)).as(statement).hasMessageContaining("is not allowed");
		}
		// a next version that does not exist, and a snapshot under a hash that is not its own
		assertThatThrownBy(() -> jdbc.execute("UPDATE digital_passport SET current_version = 2" + passport))
				.hasMessageContaining("fk_digital_passport_current");
		assertThatThrownBy(() -> jdbc.execute("""
				INSERT INTO digital_passport_version (passport_version_id, passport_id, version_number, schema_version,
					snapshot, snapshot_hash, change_reason, created_at)
				SELECT gen_random_uuid(), passport_id, 2, 1, '{}', repeat('a', 64), 'RECOVERY', now()
				FROM digital_passport
				""" + passport)).hasMessageContaining("ck_passport_version_hash");
		assertThat(passports.versions(adcId)).hasSize(1);
	}

	private String insertVersion(int number, String authenticity) {
		return """
				INSERT INTO digital_passport_version (passport_version_id, passport_id, version_number, schema_version,
					snapshot, snapshot_hash, change_reason, created_at)
				SELECT gen_random_uuid(), passport_id, %1$d, 1, s, encode(sha256(convert_to(s, 'UTF8')), 'hex'), 'RECOVERY', now()
				FROM digital_passport, LATERAL (SELECT CAST(jsonb_build_object('passportId', passport_id, 'adcId', adc_id,
					'versionNumber', %1$d, 'schemaVersion', 1, 'changeReason', 'RECOVERY', 'authenticityStatus', '%2$s',
					'status', 'ACTIVE') AS text) AS s) made WHERE adc_id = '%3$s'
				""".formatted(number, authenticity, adcId);
	}

	/** A version that does not fit could never be removed, and would block the next change, such as a refund. */
	@Test
	void theDatabaseRefusesAVersionThatDoesNotFit() {
		create(ISSUANCE);
		String point = "UPDATE digital_passport SET current_version = 2, authenticity_status = 'RECOVERED' WHERE adc_id = '"
				+ adcId + "'";

		assertThatThrownBy(() -> jdbc.execute(insertVersion(2, "VERIFIED"))).as("nothing points at it")
				.hasStackTraceContaining("is not allowed");
		assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
			jdbc.execute(insertVersion(2, "VERIFIED"));
			jdbc.execute(point);
		})).as("it says something else than the passport").hasStackTraceContaining("is not allowed");
		assertThatThrownBy(() -> jdbc.execute(insertVersion(2, "VERIFIED")
				.replace("'versionNumber', 2", "'versionNumber', 3"))).hasMessageContaining("ck_passport_version_snapshot");
		assertThatThrownBy(() -> jdbc.execute("""
				INSERT INTO digital_passport (passport_id, adc_id, current_version, authenticity_status, passport_status,
					created_at, updated_at) VALUES (gen_random_uuid(), gen_random_uuid(), 2, 'VERIFIED', 'ACTIVE', now(), now())
				""")).hasMessageContaining("is not allowed");
		assertThat(passports.versions(adcId)).hasSize(1);

		tx.executeWithoutResult(status -> {
			jdbc.execute(insertVersion(2, "RECOVERED"));
			jdbc.execute(point);
		});
		assertThat(passports.versions(adcId)).hasSize(2);
	}

	@Test
	void aTemporaryTableCannotStandInForTheCards() {
		create(ISSUANCE);
		assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
			jdbc.execute("CREATE TEMPORARY TABLE adc (adc_id UUID) ON COMMIT DROP");
			jdbc.execute("DELETE FROM public.digital_passport WHERE adc_id = '" + adcId + "'");
		})).hasMessageContaining("is not allowed");
	}

	@Test
	void aPassportGoesOnlyWithItsCard() {
		create(ISSUANCE);
		revoke();
		UUID passportId = passports.versions(adcId).get(0).passportId();

		jdbc.update("DELETE FROM adc WHERE adc_id = ?", adcId);

		assertThat(jdbc.queryForObject("SELECT count(*) FROM digital_passport_version WHERE passport_id = ?",
				Integer.class, passportId)).isZero();
	}

	/** Whoever adds one has to decide what it shows of a sealed pack and of a mint that is not confirmed (R-02). */
	@Test
	void noEndpointTouchesAPassport() {
		assertThat(requestMappingHandlerMapping.getHandlerMethods().keySet()).map(Object::toString)
				.noneMatch(mapping -> mapping.toLowerCase().contains("passport"));
	}
}
