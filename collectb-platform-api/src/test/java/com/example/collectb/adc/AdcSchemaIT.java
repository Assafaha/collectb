package com.example.collectb.adc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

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

import com.example.collectb.PostgresTestcontainerConfiguration;

/**
 * A-02: the ADC, edition_serial and edition_counter schema. Proves Liquibase applied it, that the unique
 * constraint rejects a duplicate serial (D-01 backstop), and that each CHECK constraint accepts the legal
 * D-02 combinations and rejects the illegal ones. Behaviour (allocation, transitions) is tested elsewhere.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class AdcSchemaIT {

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private MockMvc mockMvc;

	private UUID templateId;
	private UUID brandId;
	private UUID collectorId;

	@BeforeEach
	void setUp() throws Exception {
		// The development seed provides a published sample template with its brand.
		var row = jdbc.queryForMap("""
				SELECT t.template_id, c.brand_id FROM collectible_template t
				JOIN collection c ON c.collection_id = t.collection_id ORDER BY t.template_id LIMIT 1
				""");
		templateId = (UUID) row.get("template_id");
		brandId = (UUID) row.get("brand_id");
		String email = "adc-schema-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Adc Schema", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isCreated());
		collectorId = jdbc.queryForObject("""
				SELECT c.collector_id FROM collector c JOIN platform_user u ON u.user_id = c.user_id WHERE u.email = ?
				""", UUID.class, email);
	}

	@AfterEach
	void cleanUp() {
		jdbc.update("DELETE FROM edition_serial WHERE template_id = ?", templateId);
		jdbc.update("DELETE FROM edition_counter WHERE template_id = ?", templateId);
		jdbc.update("DELETE FROM adc WHERE template_id = ?", templateId);
	}

	private void insertAdc(long serial, String issuance, String mint, String asset, boolean issuedAt) {
		jdbc.update("""
				INSERT INTO adc (template_id, brand_id, initial_collector_id, serial, issuance_status, mint_status,
				                 asset_status, issued_at)
				VALUES (?, ?, ?, ?, ?, ?, ?, CASE WHEN ? THEN now() ELSE NULL END)
				""", templateId, brandId, collectorId, serial, issuance, mint, asset, issuedAt);
	}

	private static final AtomicLong NEXT_SERIAL = new AtomicLong(1_000_000L);

	/** Deterministic and collision-free within the run; steps of 10 leave room for the pool test's neighbours. */
	private static long serial() {
		return NEXT_SERIAL.getAndAdd(10);
	}

	@Test
	void theTablesExistAndANewAdcStartsPendingNotSubmittedActive() {
		long serial = serial();
		jdbc.update("INSERT INTO adc (template_id, brand_id, initial_collector_id, serial) VALUES (?, ?, ?, ?)",
				templateId, brandId, collectorId, serial);

		var row = jdbc.queryForMap("SELECT * FROM adc WHERE template_id = ? AND serial = ?", templateId, serial);
		assertThat(row.get("issuance_status")).isEqualTo("PENDING_ISSUANCE");
		assertThat(row.get("mint_status")).isEqualTo("NOT_SUBMITTED");
		assertThat(row.get("asset_status")).isEqualTo("ACTIVE");
		assertThat(row.get("version")).isEqualTo(0L);
		assertThat(jdbc.queryForObject("SELECT to_regclass('edition_serial')::text", String.class)).isEqualTo("edition_serial");
		assertThat(jdbc.queryForObject("SELECT to_regclass('edition_counter')::text", String.class)).isEqualTo("edition_counter");
	}

	@Test
	void aDuplicateSerialForTheSameTemplateIsRejected() {
		long serial = serial();
		insertAdc(serial, "PENDING_ISSUANCE", "NOT_SUBMITTED", "ACTIVE", false);

		assertThatThrownBy(() -> insertAdc(serial, "PENDING_ISSUANCE", "NOT_SUBMITTED", "ACTIVE", false))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM adc WHERE template_id = ? AND serial = ?", Integer.class,
				templateId, serial)).isEqualTo(1);
	}

	@Test
	void aCancelledAdcGivesItsSerialBackSoItCanBeIssuedAgain() {
		long serial = serial();
		insertAdc(serial, "CANCELLED", "NOT_SUBMITTED", "ACTIVE", false);

		insertAdc(serial, "PENDING_ISSUANCE", "NOT_SUBMITTED", "ACTIVE", false);

		assertThatThrownBy(() -> insertAdc(serial, "PENDING_ISSUANCE", "NOT_SUBMITTED", "ACTIVE", false))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM adc WHERE template_id = ? AND serial = ?", Integer.class,
				templateId, serial)).isEqualTo(2);
	}

	@Test
	void aSerialMustBePositiveAndReferencesMustExist() {
		assertThatThrownBy(() -> insertAdc(0, "PENDING_ISSUANCE", "NOT_SUBMITTED", "ACTIVE", false))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update(
				"INSERT INTO adc (template_id, brand_id, initial_collector_id, serial) VALUES (?, ?, ?, ?)",
				UUID.randomUUID(), brandId, collectorId, serial())).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void everyEnumValueIsAcceptedInALegalCombinationAndUnknownValuesAreRejected() {
		// every issuance, mint and asset value appears in at least one legal row (guards enum-to-CHECK drift)
		String[][] legal = {
				{ "PENDING_ISSUANCE", "NOT_SUBMITTED", "ACTIVE", "false" },
				{ "PENDING_ISSUANCE", "SUBMITTED", "ACTIVE", "false" },
				{ "PENDING_ISSUANCE", "FAILED", "ACTIVE", "false" },
				{ "ISSUANCE_FAILED", "FAILED", "ACTIVE", "false" },
				{ "CANCELLED", "NOT_SUBMITTED", "ACTIVE", "false" },
				{ "ISSUED", "CONFIRMED", "ACTIVE", "true" },
				{ "ISSUED", "CONFIRMED", "FROZEN", "true" },
				{ "ISSUED", "CONFIRMED", "REVOKED", "true" },
				{ "ISSUED", "CONFIRMED", "BURNED", "true" } };
		for (String[] combination : legal) {
			insertAdc(serial(), combination[0], combination[1], combination[2], Boolean.parseBoolean(combination[3]));
		}
		assertThat(jdbc.queryForList("SELECT DISTINCT issuance_status FROM adc WHERE template_id = ?", String.class,
				templateId)).containsExactlyInAnyOrder("PENDING_ISSUANCE", "ISSUANCE_FAILED", "CANCELLED", "ISSUED");

		for (String[] bad : new String[][] { { "DONE", "NOT_SUBMITTED", "ACTIVE" }, { "PENDING_ISSUANCE", "MINTED", "ACTIVE" },
				{ "PENDING_ISSUANCE", "NOT_SUBMITTED", "LOCKED" } }) {
			assertThatThrownBy(() -> insertAdc(serial(), bad[0], bad[1], bad[2], false))
					.isInstanceOf(DataIntegrityViolationException.class);
		}
	}

	@Test
	void theCrossFieldRulesRejectIllegalCombinations() {
		List<String[]> illegal = List.of(
				new String[] { "ISSUED", "NOT_SUBMITTED", "ACTIVE", "true" }, // issued needs a confirmed mint
				new String[] { "ISSUED", "SUBMITTED", "ACTIVE", "true" },
				new String[] { "ISSUED", "CONFIRMED", "ACTIVE", "false" }, // issued needs issued_at
				new String[] { "PENDING_ISSUANCE", "NOT_SUBMITTED", "ACTIVE", "true" }, // issued_at only when ISSUED
				new String[] { "PENDING_ISSUANCE", "NOT_SUBMITTED", "FROZEN", "false" }, // asset moves only once issued
				new String[] { "CANCELLED", "SUBMITTED", "ACTIVE", "false" }, // no token in flight when cancelled
				new String[] { "CANCELLED", "CONFIRMED", "ACTIVE", "false" },
				new String[] { "ISSUANCE_FAILED", "SUBMITTED", "ACTIVE", "false" });
		for (String[] c : illegal) {
			assertThatThrownBy(() -> insertAdc(serial(), c[0], c[1], c[2], Boolean.parseBoolean(c[3])))
					.as(String.join("/", c)).isInstanceOf(DataIntegrityViolationException.class);
		}
	}

	@Test
	void theSerialPoolEnforcesStatusAndAdcPairing() {
		long free = serial();
		long reserved = free + 1;
		insertAdc(reserved, "PENDING_ISSUANCE", "NOT_SUBMITTED", "ACTIVE", false);
		UUID adcId = jdbc.queryForObject("SELECT adc_id FROM adc WHERE template_id = ? AND serial = ?", UUID.class,
				templateId, reserved);

		jdbc.update("INSERT INTO edition_serial (template_id, serial) VALUES (?, ?)", templateId, free);
		jdbc.update("INSERT INTO edition_serial (template_id, serial, status, adc_id) VALUES (?, ?, 'RESERVED', ?)",
				templateId, reserved, adcId);
		assertThat(jdbc.queryForObject("SELECT status FROM edition_serial WHERE template_id = ? AND serial = ?",
				String.class, templateId, free)).isEqualTo("FREE");

		// FREE with an adc, RESERVED/CONFIRMED without one, an unknown status, a duplicate pool row and a second row for the same ADC
		assertThatThrownBy(() -> jdbc.update(
				"INSERT INTO edition_serial (template_id, serial, status, adc_id) VALUES (?, ?, 'FREE', ?)", templateId,
				free + 2, adcId)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("INSERT INTO edition_serial (template_id, serial, status) VALUES (?, ?, 'RESERVED')",
				templateId, free + 3)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("INSERT INTO edition_serial (template_id, serial, status) VALUES (?, ?, 'CONFIRMED')",
				templateId, free + 4)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("INSERT INTO edition_serial (template_id, serial, status) VALUES (?, ?, 'TAKEN')",
				templateId, free + 5)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("INSERT INTO edition_serial (template_id, serial) VALUES (?, ?)", templateId, free))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update(
				"INSERT INTO edition_serial (template_id, serial, status, adc_id) VALUES (?, ?, 'RESERVED', ?)", templateId,
				free + 6, adcId)).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void theEditionCounterAcceptsOpenAndCappedEditionsAndRejectsBadValues() {
		jdbc.update("INSERT INTO edition_counter (template_id, max_serial) VALUES (?, ?)", templateId, 100L);
		assertThat(jdbc.queryForObject("SELECT next_serial FROM edition_counter WHERE template_id = ?", Long.class,
				templateId)).isEqualTo(1L);
		jdbc.update("UPDATE edition_counter SET max_serial = NULL WHERE template_id = ?", templateId);

		assertThatThrownBy(() -> jdbc.update("UPDATE edition_counter SET next_serial = 0 WHERE template_id = ?", templateId))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("UPDATE edition_counter SET max_serial = 0 WHERE template_id = ?", templateId))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update("INSERT INTO edition_counter (template_id) VALUES (?)", templateId))
				.isInstanceOf(DataIntegrityViolationException.class);
	}
}
