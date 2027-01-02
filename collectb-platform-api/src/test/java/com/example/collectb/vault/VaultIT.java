package com.example.collectb.vault;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.entity.Adc;
import com.example.collectb.adc.model.AcquisitionType;
import com.example.collectb.adc.model.OwnershipStatus;
import com.example.collectb.adc.repository.AdcRepository;
import com.example.collectb.adc.service.OwnershipLedgerService;

/** R-01: a collector's Vault is what the ownership ledger says they hold now, and nobody else's. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class VaultIT {

	private static final String VAULT = "/api/v1/collectors/me/adcs";
	private static final AtomicLong NEXT_SERIAL = new AtomicLong(6_000_000L);

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private AdcRepository adcRepository;

	@Autowired
	private OwnershipLedgerService ledger;

	private final List<UUID> adcIds = new ArrayList<>();
	private UUID templateId;
	private UUID brandId;
	private String templateName;
	private int editionSize;
	private Collector alice;
	private Collector bob;

	private record Collector(String token, UUID collectorId) {
	}

	@BeforeEach
	void setUp() throws Exception {
		var row = jdbc.queryForMap("""
				SELECT t.template_id, t.display_name, t.edition_size, c.brand_id FROM collectible_template t
				JOIN collection c ON c.collection_id = t.collection_id ORDER BY t.template_id LIMIT 1
				""");
		templateId = (UUID) row.get("template_id");
		brandId = (UUID) row.get("brand_id");
		templateName = (String) row.get("display_name");
		editionSize = (Integer) row.get("edition_size");
		alice = registerCollector();
		bob = registerCollector();
	}

	@AfterEach
	void cleanUp() {
		for (UUID adcId : adcIds) {
			jdbc.update("DELETE FROM ownership_record WHERE adc_id = ?", adcId);
			jdbc.update("DELETE FROM adc WHERE adc_id = ?", adcId);
		}
		adcIds.clear();
	}

	private Collector registerCollector() throws Exception {
		String email = "vault-" + UUID.randomUUID() + "@example.com";
		String response = mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Vault", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString();
		UUID collectorId = jdbc.queryForObject(
				"SELECT c.collector_id FROM collector c JOIN platform_user u ON u.user_id = c.user_id WHERE u.email = ?",
				UUID.class, email);
		jdbc.update("UPDATE collector SET birth_date = DATE '1990-01-01', age_confirmed_at = now(), country = 'US', region = 'NY' WHERE collector_id = ?", collectorId);
		return new Collector(response.split("\"accessToken\":\"")[1].split("\"")[0], collectorId);
	}

	/** A fresh user whose only role is the given platform or brand one, signed in so the token carries real grants. */
	private String tokenWithOnlyRole(String roleName, String scopeType, UUID scopeId) throws Exception {
		Collector user = registerCollector();
		String email = jdbc.queryForObject(
				"SELECT u.email FROM platform_user u JOIN collector c ON c.user_id = u.user_id WHERE c.collector_id = ?",
				String.class, user.collectorId());
		jdbc.update("""
				UPDATE role_assignment SET role_id = (SELECT role_id FROM role WHERE role_name = ?),
						scope_type = ?, scope_id = ?
				WHERE user_id = (SELECT user_id FROM platform_user WHERE email = ?)
				""", roleName, scopeType, scopeId, email);
		String response = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return response.split("\"accessToken\":\"")[1].split("\"")[0];
	}

	private static Instant base() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS).minusSeconds(3600);
	}

	private UUID adcHeldBy(Collector collector, Instant since) {
		UUID adcId = adcRepository
				.saveAndFlush(Adc.pending(templateId, brandId, collector.collectorId(), NEXT_SERIAL.getAndIncrement()))
				.getAdcId();
		adcIds.add(adcId);
		ledger.openInitial(adcId, collector.collectorId(), null, since);
		return adcId;
	}

	private ResultActions vault(String token, String query) throws Exception {
		return mockMvc.perform(get(VAULT + query).header("Authorization", "Bearer " + token));
	}

	@Test
	void aCollectorSeesTheirOwnAdcsNewestFirstAndNoOneElses() throws Exception {
		UUID older = adcHeldBy(alice, base());
		UUID newer = adcHeldBy(alice, base().plusSeconds(60));
		UUID bobs = adcHeldBy(bob, base());

		vault(alice.token(), "")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalItems").value(2))
				.andExpect(jsonPath("$.items[0].adcId").value(newer.toString()))
				.andExpect(jsonPath("$.items[1].adcId").value(older.toString()))
				.andExpect(jsonPath("$.items[0].templateName").value(templateName))
				.andExpect(jsonPath("$.items[0].editionSize").value(editionSize))
				.andExpect(jsonPath("$.items[0].collectionId").value(jdbc.queryForObject(
						"select collection_id::text from collectible_template where display_name = ?", String.class,
						templateName)))
				.andExpect(jsonPath("$.items[0].collectionName").value(jdbc.queryForObject("""
						select c.name from collection c join collectible_template t using (collection_id)
						where t.display_name = ?""", String.class, templateName)))
				.andExpect(jsonPath("$.items[0].acquisitionType").value("ISSUANCE"))
				.andExpect(jsonPath("$.items[0].issuanceStatus").value("PENDING_ISSUANCE"));
		vault(bob.token(), "")
				.andExpect(jsonPath("$.totalItems").value(1))
				.andExpect(jsonPath("$.items[0].adcId").value(bobs.toString()));
	}

	@Test
	void anItemKeepsItsBrandNameWhenTheBrandIsNoLongerActive() throws Exception {
		adcHeldBy(alice, base());
		var brand = jdbc.queryForMap("SELECT name, license_status FROM brand WHERE brand_id = ?", brandId);
		jdbc.update("UPDATE brand SET license_status = 'SUSPENDED' WHERE brand_id = ?", brandId);
		try {
			vault(alice.token(), "")
					.andExpect(status().isOk())
					.andExpect(jsonPath("$.items[0].brandId").value(brandId.toString()))
					.andExpect(jsonPath("$.items[0].brandName").value(brand.get("name")));
		} finally {
			jdbc.update("UPDATE brand SET license_status = ? WHERE brand_id = ?", brand.get("license_status"), brandId);
		}
	}

	@Test
	void aCollectorIdInTheRequestIsIgnored() throws Exception {
		adcHeldBy(bob, base());

		vault(alice.token(), "?collectorId=" + bob.collectorId())
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalItems").value(0))
				.andExpect(jsonPath("$.items").isEmpty());
	}

	@Test
	void theVaultFollowsTheLedgerAfterATransferAndARevocation() throws Exception {
		UUID moved = adcHeldBy(alice, base());
		UUID revoked = adcHeldBy(alice, base());
		ledger.transfer(moved, bob.collectorId(), null, AcquisitionType.TRANSFER, base().plusSeconds(60));
		ledger.closeWithoutSuccessor(revoked, OwnershipStatus.REVOKED, base().plusSeconds(60));

		vault(alice.token(), "").andExpect(jsonPath("$.totalItems").value(0));
		vault(bob.token(), "")
				.andExpect(jsonPath("$.totalItems").value(1))
				.andExpect(jsonPath("$.items[0].adcId").value(moved.toString()))
				.andExpect(jsonPath("$.items[0].acquisitionType").value("TRANSFER"));
	}

	@Test
	void pagesAreBoundedAndDoNotOverlap() throws Exception {
		Instant same = base();
		List<String> held = new ArrayList<>();
		for (int i = 0; i < 3; i++) {
			held.add(adcHeldBy(alice, same).toString());
		}

		List<String> seen = new ArrayList<>();
		for (int page = 0; page < 2; page++) {
			String body = vault(alice.token(), "?size=2&page=" + page)
					.andExpect(status().isOk())
					.andExpect(jsonPath("$.totalItems").value(3))
					.andExpect(jsonPath("$.totalPages").value(2))
					.andReturn().getResponse().getContentAsString();
			for (String part : body.split("\"adcId\":\"")) {
				if (!part.startsWith("{")) {
					seen.add(part.substring(0, 36));
				}
			}
		}
		assertThat(seen).containsExactlyInAnyOrderElementsOf(held);
	}

	@Test
	void suspensionStopsActionsButDoesNotHideWhatACollectorHolds() throws Exception {
		adcHeldBy(alice, base());
		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED' WHERE collector_id = ?", alice.collectorId());

		vault(alice.token(), "").andExpect(status().isOk()).andExpect(jsonPath("$.totalItems").value(1));
	}

	@Test
	void outOfRangePagingIsRejected() throws Exception {
		for (String query : List.of("?size=0", "?size=101", "?page=-1", "?page=2147483647&size=100", "?page=x")) {
			vault(alice.token(), query).andExpect(status().isBadRequest());
		}
		vault(alice.token(), "?size=100").andExpect(status().isOk());
	}

	@Test
	void adminsHaveNoVaultAndAnonymousCallersAreNotServed() throws Exception {
		adcHeldBy(alice, base());

		vault(tokenWithOnlyRole("PLATFORM_ADMIN", "PLATFORM", null), "").andExpect(status().isForbidden());
		vault(tokenWithOnlyRole("BRAND_ADMIN", "BRAND", brandId), "?collectorId=" + alice.collectorId())
				.andExpect(status().isForbidden());
		mockMvc.perform(get(VAULT))
				.andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(401, 302));
	}
}
