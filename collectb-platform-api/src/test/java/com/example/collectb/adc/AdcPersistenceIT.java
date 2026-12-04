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
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.entity.Adc;
import com.example.collectb.adc.model.AdcTransitionException;
import com.example.collectb.adc.model.AssetStatus;
import com.example.collectb.adc.model.IssuanceStatus;
import com.example.collectb.adc.model.MintStatus;
import com.example.collectb.adc.repository.AdcRepository;

/** A-03: the Adc entity maps onto the A-02 schema, the guard's results persist, and the version increments. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class AdcPersistenceIT {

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
		String email = "adc-persist-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Adc Persist", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isCreated());
		collectorId = jdbc.queryForObject("""
				SELECT c.collector_id FROM collector c JOIN platform_user u ON u.user_id = c.user_id WHERE u.email = ?
				""", UUID.class, email);
	}

	@AfterEach
	void cleanUp() {
		jdbc.update("DELETE FROM adc WHERE template_id = ?", templateId);
	}

	private static final AtomicLong NEXT_SERIAL = new AtomicLong(2_000_000L);

	private static long serial() {
		return NEXT_SERIAL.getAndIncrement();
	}

	@Test
	void aNewAdcRoundTripsWithItsInitialStateAndAVersion() {
		Adc saved = adcRepository.saveAndFlush(Adc.pending(templateId, brandId, collectorId, serial()));

		Adc loaded = adcRepository.findById(saved.getAdcId()).orElseThrow();
		assertThat(loaded.getIssuanceStatus()).isEqualTo(IssuanceStatus.PENDING_ISSUANCE);
		assertThat(loaded.getMintStatus()).isEqualTo(MintStatus.NOT_SUBMITTED);
		assertThat(loaded.getAssetStatus()).isEqualTo(AssetStatus.ACTIVE);
		assertThat(loaded.getTemplateId()).isEqualTo(templateId);
		assertThat(loaded.getBrandId()).isEqualTo(brandId);
		assertThat(loaded.getInitialCollectorId()).isEqualTo(collectorId);
		assertThat(loaded.getCreatedAt()).isNotNull();
		assertThat(loaded.getVersion()).isZero();
	}

	@Test
	void guardedTransitionsPersistAndOneSaveBumpsTheVersionOnce() {
		UUID id = adcRepository.saveAndFlush(Adc.pending(templateId, brandId, collectorId, serial())).getAdcId();

		tx.executeWithoutResult(s -> {
			Adc adc = adcRepository.findById(id).orElseThrow();
			adc.transitionMint(MintStatus.SUBMITTED);
			adc.transitionMint(MintStatus.CONFIRMED);
			adc.transitionIssuance(IssuanceStatus.ISSUED, null);
			adc.transitionAsset(AssetStatus.FROZEN);
		});

		Adc reloaded = adcRepository.findById(id).orElseThrow();
		assertThat(reloaded.getIssuanceStatus()).isEqualTo(IssuanceStatus.ISSUED);
		assertThat(reloaded.getMintStatus()).isEqualTo(MintStatus.CONFIRMED);
		assertThat(reloaded.getAssetStatus()).isEqualTo(AssetStatus.FROZEN);
		assertThat(reloaded.getIssuedAt()).isNotNull();
		assertThat(reloaded.getVersion()).isEqualTo(1L);
	}

	@Test
	void aFailedIssuanceKeepsItsReasonUntilRetriedThenIssuesAndTheRowSatisfiesTheChecks() {
		UUID id = adcRepository.saveAndFlush(Adc.pending(templateId, brandId, collectorId, serial())).getAdcId();
		tx.executeWithoutResult(s -> {
			Adc adc = adcRepository.findById(id).orElseThrow();
			adc.transitionMint(MintStatus.SUBMITTED);
			adc.transitionMint(MintStatus.FAILED);
			adc.transitionIssuance(IssuanceStatus.ISSUANCE_FAILED, "chain rejected the mint");
		});
		assertThat(jdbc.queryForObject("SELECT failure_reason FROM adc WHERE adc_id = ?", String.class, id))
				.isEqualTo("chain rejected the mint");

		// retry carries mint FAILED back to PENDING_ISSUANCE: a combination the CHECKs must accept
		tx.executeWithoutResult(s -> adcRepository.findById(id).orElseThrow()
				.transitionIssuance(IssuanceStatus.PENDING_ISSUANCE, null));
		assertThat(jdbc.queryForObject("SELECT failure_reason FROM adc WHERE adc_id = ?", String.class, id)).isNull();

		tx.executeWithoutResult(s -> {
			Adc adc = adcRepository.findById(id).orElseThrow();
			adc.transitionMint(MintStatus.SUBMITTED);
			adc.transitionMint(MintStatus.CONFIRMED);
			adc.transitionIssuance(IssuanceStatus.ISSUED, null);
		});
		assertThat(jdbc.queryForObject("SELECT issuance_status FROM adc WHERE adc_id = ?", String.class, id))
				.isEqualTo("ISSUED");
	}

	@Test
	void aRejectedMoveLeavesThePersistedRowUnchanged() {
		UUID id = adcRepository.saveAndFlush(Adc.pending(templateId, brandId, collectorId, serial())).getAdcId();

		assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
			Adc adc = adcRepository.findById(id).orElseThrow();
			adc.transitionIssuance(IssuanceStatus.ISSUED, null);
		})).isInstanceOf(AdcTransitionException.class);

		var row = jdbc.queryForMap("SELECT issuance_status, mint_status, version FROM adc WHERE adc_id = ?", id);
		assertThat(row.get("issuance_status")).isEqualTo("PENDING_ISSUANCE");
		assertThat(row.get("mint_status")).isEqualTo("NOT_SUBMITTED");
		assertThat(row.get("version")).isEqualTo(0L);
	}

	@Test
	void aStaleWriteIsRejectedByTheVersionCheck() {
		UUID id = adcRepository.saveAndFlush(Adc.pending(templateId, brandId, collectorId, serial())).getAdcId();
		Adc first = adcRepository.findById(id).orElseThrow();
		Adc second = adcRepository.findById(id).orElseThrow();

		first.transitionMint(MintStatus.SUBMITTED);
		adcRepository.saveAndFlush(first);
		second.transitionMint(MintStatus.SUBMITTED);

		assertThatThrownBy(() -> adcRepository.saveAndFlush(second))
				.isInstanceOf(ObjectOptimisticLockingFailureException.class);
	}
}
