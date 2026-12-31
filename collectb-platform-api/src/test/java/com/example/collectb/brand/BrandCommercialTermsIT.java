package com.example.collectb.brand;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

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
import com.example.collectb.brand.model.PayoutSchedule;
import com.example.collectb.brand.service.BrandCommercialTermsPort;
import com.example.collectb.brand.service.CommercialTerms;

/** PK-40: versioned brand commercial terms, their platform defaults, and who may see or change them. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class BrandCommercialTermsIT {

	private static final String CONTRACT = """
			{"platformFeeBps": 1500, "payoutCurrency": "EUR", "minimumPayoutMinor": 5000}
			""";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private BrandCommercialTermsPort port;

	private String admin;
	private UUID brandId;

	@BeforeEach
	void setUp() throws Exception {
		admin = userWith("PLATFORM_ADMIN", "PLATFORM", null);
		brandId = newBrand();
	}

	private UUID newBrand() throws Exception {
		String code = "terms-" + UUID.randomUUID().toString().substring(0, 8);
		String response = mockMvc.perform(post("/api/v1/brands").header("Authorization", "Bearer " + admin)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"brandCode": "%s", "name": "%s"}
						""".formatted(code, code + "-name")))
				.andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString();
		return UUID.fromString(response.split("\"brandId\":\"")[1].split("\"")[0]);
	}

	/** A fresh user holding only the given role. */
	private String userWith(String role, String scopeType, UUID scopeId) throws Exception {
		String email = "terms-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Terms", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isCreated());
		jdbc.update("""
				UPDATE role_assignment SET role_id = (SELECT role_id FROM role WHERE role_name = ?),
						scope_type = ?, scope_id = ?
				WHERE user_id = (SELECT user_id FROM platform_user WHERE email = ?)
				""", role, scopeType, scopeId, email);
		String response = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return response.split("\"accessToken\":\"")[1].split("\"")[0];
	}

	private ResultActions add(String token, UUID brand, String body) throws Exception {
		return mockMvc.perform(post("/api/v1/admin/brands/" + brand + "/commercial-terms")
				.header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON).content(body));
	}

	private ResultActions read(String token, UUID brand) throws Exception {
		return mockMvc.perform(get("/api/v1/brands/" + brand + "/commercial-terms")
				.header("Authorization", "Bearer " + token));
	}

	@Test
	void aBrandWithoutTermsResolvesToThePlatformDefaultsWithNoFee() throws Exception {
		CommercialTerms terms = port.termsAt(brandId, Instant.now());

		assertThat(terms.fromContract()).isFalse();
		assertThat(terms.holdMinutes()).isEqualTo(10);
		assertThat(terms.payoutSchedule()).isEqualTo(PayoutSchedule.MONTHLY);
		assertThat(terms.reserveDays()).isEqualTo(14);
		assertThat(terms.platformFeeBps()).isNull();
		assertThat(terms.payoutCurrency()).isNull();
		assertThat(terms.minimumPayoutMinor()).isNull();
		read(admin, brandId).andExpect(status().isOk())
				.andExpect(jsonPath("$.current.platformFeeBps").value(nullValue()))
				.andExpect(jsonPath("$.versions").isEmpty());
	}

	@Test
	void anOlderSaleKeepsTheTermsThatWereInForceThen() throws Exception {
		Instant beforeContract = Instant.now().minusSeconds(1); // the clock moves in steps, so now can be the contract's start
		add(admin, brandId, CONTRACT).andExpect(status().isCreated())
				.andExpect(jsonPath("$.holdMinutes").value(10))
				.andExpect(jsonPath("$.reserveDays").value(14));
		Instant underFirst = Instant.now();
		Instant later = Instant.now().plus(30, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
		add(admin, brandId, """
				{"platformFeeBps": 2000, "payoutCurrency": "USD", "minimumPayoutMinor": 0, "holdMinutes": 20,
				 "payoutSchedule": "WEEKLY", "reserveDays": 30, "effectiveFrom": "%s"}
				""".formatted(later)).andExpect(status().isCreated());

		assertThat(port.termsAt(brandId, beforeContract).fromContract()).isFalse();
		assertThat(port.termsAt(brandId, underFirst).platformFeeBps()).isEqualTo(1500);
		assertThat(port.termsAt(brandId, later).platformFeeBps()).isEqualTo(2000);
		assertThat(port.termsAt(brandId, later).holdMinutes()).isEqualTo(20);
		read(admin, brandId)
				.andExpect(jsonPath("$.current.platformFeeBps").value(1500))
				.andExpect(jsonPath("$.versions.length()").value(2));
	}

	@Test
	void theReserveShareDefaultsToTheWholeNetAndStaysWithinIt() throws Exception {
		add(admin, brandId, CONTRACT).andExpect(status().isCreated()).andExpect(jsonPath("$.reserveBps").value(10000));
		String shared = """
				{"platformFeeBps": 1, "payoutCurrency": "EUR", "minimumPayoutMinor": 0, "reserveBps": %s,
				 "effectiveFrom": "2090-01-01T00:00:00Z"}
				""";
		add(admin, brandId, shared.formatted(10001)).andExpect(status().isBadRequest());
		add(admin, brandId, shared.formatted(-1)).andExpect(status().isBadRequest());
		add(admin, brandId, shared.formatted(2500)).andExpect(status().isCreated())
				.andExpect(jsonPath("$.reserveBps").value(2500));
	}

	@Test
	void backdatedRepeatedAndOutOfRangeVersionsAreRejected() throws Exception {
		for (String body : new String[] {
				"{\"payoutCurrency\": \"EUR\", \"minimumPayoutMinor\": 0}",
				"{\"platformFeeBps\": 10001, \"payoutCurrency\": \"EUR\", \"minimumPayoutMinor\": 0}",
				"{\"platformFeeBps\": 1, \"payoutCurrency\": \"eur\", \"minimumPayoutMinor\": 0}",
				"{\"platformFeeBps\": 1, \"payoutCurrency\": \"ZZZ\", \"minimumPayoutMinor\": 0}",
				"{\"platformFeeBps\": 1, \"payoutCurrency\": \"EUR\", \"minimumPayoutMinor\": -1}",
				"{\"platformFeeBps\": 1, \"payoutCurrency\": \"EUR\", \"minimumPayoutMinor\": 0, \"holdMinutes\": 4}",
				"{\"platformFeeBps\": 1, \"payoutCurrency\": \"EUR\", \"minimumPayoutMinor\": 0, \"holdMinutes\": 31}",
				"{\"platformFeeBps\": 1, \"payoutCurrency\": \"EUR\", \"minimumPayoutMinor\": 0, \"effectiveFrom\": \"2020-01-01T00:00:00Z\"}",
				"{\"platformFeeBps\": 1, \"payoutCurrency\": \"XXX\", \"minimumPayoutMinor\": 0}",
				"{\"platformFeeBps\": 15.9, \"payoutCurrency\": \"EUR\", \"minimumPayoutMinor\": 0}",
				"{\"platformFeeBps\": 1, \"payoutCurrency\": \"EUR\", \"minimumPayoutMinor\": 0, \"effectiveFrm\": \"2090-01-01T00:00:00Z\"}",
		}) {
			add(admin, brandId, body).andExpect(status().isBadRequest());
		}
		String future = """
				{"platformFeeBps": 1, "payoutCurrency": "EUR", "minimumPayoutMinor": 0, "effectiveFrom": "2090-01-01T00:00:00Z"}
				""";
		add(admin, brandId, future).andExpect(status().isCreated());
		add(admin, brandId, future).andExpect(status().isConflict());
		add(admin, UUID.randomUUID(), CONTRACT).andExpect(status().isNotFound());
	}

	@Test
	void onlyTheBrandsOwnAdminsAndPlatformAdminsMayReadAndOnlyPlatformAdminsMayChange() throws Exception {
		UUID otherBrand = newBrand();
		add(admin, brandId, CONTRACT).andExpect(status().isCreated());
		String brandAdmin = userWith("BRAND_ADMIN", "BRAND", brandId);

		read(brandAdmin, brandId).andExpect(status().isOk()).andExpect(jsonPath("$.current.platformFeeBps").value(1500));
		read(brandAdmin, otherBrand).andExpect(status().isForbidden());
		add(brandAdmin, brandId, CONTRACT).andExpect(status().isForbidden());
		// an unknown brand looks the same as someone else's
		read(brandAdmin, UUID.randomUUID()).andExpect(status().isForbidden());
		mockMvc.perform(get("/api/v1/admin/brands/" + brandId + "/commercial-terms")
				.header("Authorization", "Bearer " + brandAdmin))
				.andExpect(status().isForbidden());
		for (String role : new String[] {"BRAND_EDITOR", "BRAND_VIEWER"}) {
			read(userWith(role, "BRAND", brandId), brandId).andExpect(status().isForbidden());
		}
		read(userWith("COLLECTOR", "COLLECTOR", null), brandId).andExpect(status().isForbidden());
		mockMvc.perform(get("/api/v1/brands/" + brandId + "/commercial-terms"))
				.andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(401, 403, 302));
	}
}
