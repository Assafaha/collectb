package com.example.collectb.adc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

import com.example.collectb.OwnerJdbc;
import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.entity.Adc;
import com.example.collectb.adc.entity.RegistryEntry;
import com.example.collectb.adc.model.RegistrationStatus;
import com.example.collectb.adc.repository.AdcRepository;
import com.example.collectb.adc.repository.RegistryEntryRepository;

/** A-11: one registry entry per ADC, enforced by the database. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class RegistryEntryIT {

	private static final AtomicLong NEXT_SERIAL = new AtomicLong(5_000_000L);
	private static final String HASH = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

	@Autowired
	private RegistryEntryRepository registry;

	@Autowired
	private AdcRepository adcRepository;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private MockMvc mockMvc;

	private UUID templateId;
	private UUID adcId;

	@BeforeEach
	void setUp() throws Exception {
		var row = jdbc.queryForMap("""
				SELECT t.template_id, c.brand_id FROM collectible_template t
				JOIN collection c ON c.collection_id = t.collection_id ORDER BY t.template_id LIMIT 1
				""");
		templateId = (UUID) row.get("template_id");
		String email = "reg-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Registry", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isCreated());
		UUID collectorId = jdbc.queryForObject("SELECT c.collector_id FROM collector c JOIN platform_user u ON u.user_id = c.user_id WHERE u.email = ?",
				UUID.class, email);
		adcId = adcRepository.saveAndFlush(
				Adc.pending(templateId, (UUID) row.get("brand_id"), collectorId, NEXT_SERIAL.getAndIncrement())).getAdcId();
	}

	@AfterEach
	void cleanUp() {
		jdbc.update("DELETE FROM adc WHERE adc_id = ?", adcId);
	}

	@Test
	void anAdcGetsOneRegisteredEntryWithItsHash() {
		registry.saveAndFlush(RegistryEntry.register(adcId, HASH));

		RegistryEntry found = registry.findByAdcId(adcId).orElseThrow();
		assertThat(found.getRegistrationStatus()).isEqualTo(RegistrationStatus.REGISTERED);
		assertThat(found.getAuthenticityHash()).isEqualTo(HASH);
		assertThat(found.getRegisteredAt()).isNotNull();
	}

	@Test
	void aSecondEntryForTheSameAdcIsRejected() {
		registry.saveAndFlush(RegistryEntry.register(adcId, HASH));

		assertThatThrownBy(() -> registry.saveAndFlush(RegistryEntry.register(adcId, HASH.replace('0', 'a'))))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM registry_entry WHERE adc_id = ?", Integer.class, adcId))
				.isEqualTo(1);
	}

	@Test
	void theHashMustBeLowercaseHexSha256InTheEntityAndTheDatabase() {
		for (String bad : new String[] { null, "", "abc", HASH.toUpperCase(), HASH + "0", "g".repeat(64) }) {
			assertThatThrownBy(() -> RegistryEntry.register(adcId, bad)).isInstanceOf(IllegalArgumentException.class);
		}
		assertThatThrownBy(() -> jdbc.update("INSERT INTO registry_entry (adc_id, authenticity_hash) VALUES (?, ?)", adcId,
				"not-a-hash")).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbc.update(
				"INSERT INTO registry_entry (adc_id, authenticity_hash, registration_status) VALUES (?, ?, 'LOST')", adcId,
				HASH)).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void onlyTheStatusOfAnEntryCanChange() {
		jdbc.update("INSERT INTO registry_entry (adc_id, authenticity_hash, proof_salt) VALUES (?, ?, ?)", adcId, HASH,
				new byte[32]);
		for (String change : new String[] { "authenticity_hash = repeat('a', 64)", "proof_salt = decode(repeat('01', 32), 'hex')",
				"proof_salt = NULL", "adc_id = gen_random_uuid()", "registry_entry_id = gen_random_uuid()",
				"registered_at = now() - interval '1 day'",
				"registration_status = 'REVOKED', authenticity_hash = repeat('a', 64)" }) {
			assertThatThrownBy(() -> jdbc.update("UPDATE registry_entry SET " + change + " WHERE adc_id = ?", adcId))
					.as(change).isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("is not allowed");
		}

		jdbc.update("UPDATE registry_entry SET registration_status = 'REVOKED' WHERE adc_id = ?", adcId);

		assertThat(registry.findByAdcId(adcId).orElseThrow().getRegistrationStatus()).isEqualTo(RegistrationStatus.REVOKED);
	}

	@Test
	void anEntryGoesOnlyWithItsCard() {
		registry.saveAndFlush(RegistryEntry.register(adcId, HASH));
		for (String removal : new String[] { "DELETE FROM registry_entry WHERE adc_id = '" + adcId + "'", "TRUNCATE registry_entry",
				"CREATE TEMPORARY TABLE adc (adc_id UUID) ON COMMIT DROP; DELETE FROM public.registry_entry WHERE adc_id = '"
						+ adcId + "'" }) {
			assertThatThrownBy(() -> OwnerJdbc.of(jdbc).execute(removal)).as(removal).hasMessageContaining("is not allowed");
		}

		jdbc.update("DELETE FROM adc WHERE adc_id = ?", adcId);

		assertThat(registry.findByAdcId(adcId)).isEmpty();
	}

	@Test
	void everyRegistrationStatusIsAcceptedByTheDatabase() {
		registry.saveAndFlush(RegistryEntry.register(adcId, HASH));
		for (RegistrationStatus status : RegistrationStatus.values()) {
			jdbc.update("UPDATE registry_entry SET registration_status = ? WHERE adc_id = ?", status.name(), adcId);
		}
		assertThat(registry.findByAdcId(adcId).orElseThrow().getRegistrationStatus()).isEqualTo(RegistrationStatus.SUPERSEDED);
	}
}
