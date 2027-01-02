package com.example.collectb.collector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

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
import com.example.collectb.collector.web.CollectorProfileResponse;

/** R-17: a collector sets their own birth date, country and state; nobody else's, and the birth date only once. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class CollectorDetailsIT {

	private static final String PROFILE = "/api/v1/collectors/me/profile";

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private com.example.collectb.collector.service.CollectorService collectors;

	private record Account(String token, UUID userId) {
	}

	private Account register() throws Exception {
		String email = "details-" + UUID.randomUUID() + "@example.com";
		String response = mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Detail Test", "password": "Abc12345!"}
						""".formatted(email))).andExpect(status().isCreated()).andReturn().getResponse()
				.getContentAsString();
		return new Account(response.split("\"accessToken\":\"")[1].split("\"")[0],
				jdbc.queryForObject("SELECT user_id FROM platform_user WHERE email = ?", UUID.class, email));
	}

	private ResultActions declare(Account account, String body) throws Exception {
		return mockMvc.perform(put(PROFILE).header("Authorization", "Bearer " + account.token())
				.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	private static String body(String birthDate, String country, String region) {
		return "{\"birthDate\":" + (birthDate == null ? "null" : "\"" + birthDate + "\"") + ",\"country\":\""
				+ country + "\",\"region\":" + (region == null ? "null" : "\"" + region + "\"") + "}";
	}

	@Test
	void aCollectorSetsAndReadsTheirOwnDetails() throws Exception {
		Account ada = register();
		Account bob = register();

		declare(ada, body("1990-04-12", "us", "ny")).andExpect(status().isOk())
				.andExpect(jsonPath("$.birthDate").value("1990-04-12"))
				.andExpect(jsonPath("$.country").value("US"))
				.andExpect(jsonPath("$.region").value("NY"))
				.andExpect(jsonPath("$.ageConfirmedAt").exists());
		mockMvc.perform(get("/api/v1/collectors/me").header("Authorization", "Bearer " + ada.token()))
				.andExpect(jsonPath("$.birthDate").value("1990-04-12"));
		// the other collector's profile is untouched
		mockMvc.perform(get("/api/v1/collectors/me").header("Authorization", "Bearer " + bob.token()))
				.andExpect(jsonPath("$.birthDate").doesNotExist()).andExpect(jsonPath("$.country").doesNotExist());
		assertThat(jdbc.queryForObject("SELECT count(*) FROM collector WHERE birth_date IS NOT NULL AND user_id = ?",
				Integer.class, bob.userId())).isZero();
	}

	@Test
	void theBirthDateIsConfirmedOnceAndThePlaceCanMove() throws Exception {
		Account ada = register();
		declare(ada, body("1990-04-12", "US", "NY")).andExpect(status().isOk());
		Object confirmedAt = jdbc.queryForObject("SELECT age_confirmed_at FROM collector WHERE user_id = ?",
				Object.class, ada.userId());

		declare(ada, body("1980-01-01", "US", "NY")).andExpect(status().isConflict());
		declare(ada, body(null, "CA", "ignored")).andExpect(status().isOk())
				.andExpect(jsonPath("$.birthDate").value("1990-04-12"))
				.andExpect(jsonPath("$.country").value("CA"))
				.andExpect(jsonPath("$.region").doesNotExist());
		declare(ada, body("1990-04-12", "US", "TX")).andExpect(status().isOk())
				.andExpect(jsonPath("$.region").value("TX"));

		assertThat(jdbc.queryForObject("SELECT age_confirmed_at FROM collector WHERE user_id = ?", Object.class,
				ada.userId())).isEqualTo(confirmedAt);
	}

	@Test
	void aSuspendedCollectorCannotChangeTheirPlace() throws Exception {
		Account ada = register();
		declare(ada, body("1990-04-12", "US", "NY")).andExpect(status().isOk());
		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED' WHERE user_id = ?", ada.userId());

		declare(ada, body("1990-04-12", "CA", null)).andExpect(status().isConflict());
		assertThat(jdbc.queryForObject("SELECT country FROM collector WHERE user_id = ?", String.class, ada.userId()))
				.isEqualTo("US");
	}

	@Test
	void badDetailsAreRefusedAndNothingIsSaved() throws Exception {
		Account ada = register();
		String tomorrow = LocalDate.now(ZoneOffset.UTC).plusDays(1).toString();
		for (String bad : new String[] { body(null, "US", "NY"), body(tomorrow, "US", "NY"),
				body("1700-01-01", "US", "NY"), body("1990-04-12", "ZZ", null), body("1990-04-12", "", null),
				body("1990-04-12", "US", null), body("1990-04-12", "US", "ZZ"),
				"{\"birthDate\":\"not a date\",\"country\":\"US\",\"region\":\"NY\"}" }) {
			declare(ada, bad).andExpect(status().isBadRequest());
		}
		assertThat(jdbc.queryForObject("SELECT count(*) FROM collector WHERE user_id = ? AND (birth_date IS NOT NULL "
				+ "OR country IS NOT NULL)", Integer.class, ada.userId())).isZero();
	}

	@Test
	void onlyACollectorCanUseItAndAdminsDoNotSeeTheBirthDate() throws Exception {
		mockMvc.perform(put(PROFILE).contentType(MediaType.APPLICATION_JSON).content(body("1990-04-12", "US", "NY")))
				.andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(401, 403, 302));
		String admin = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "padmin@example.com", "password": "abc123"}
						""")).andReturn().getResponse().getContentAsString();
		mockMvc.perform(put(PROFILE).header("Authorization", "Bearer " + admin.split("\"accessToken\":\"")[1].split("\"")[0])
				.contentType(MediaType.APPLICATION_JSON).content(body("1990-04-12", "US", "NY")))
				.andExpect(status().isForbidden());

		Account ada = register();
		declare(ada, body("1990-04-12", "US", "NY")).andExpect(status().isOk());
		CollectorProfileResponse adminView = CollectorProfileResponse.from(collectors.getByUserId(ada.userId()));
		assertThat(adminView.birthDate()).isNull();
		assertThat(adminView.ageConfirmedAt()).isNotNull();
		assertThat(adminView.country()).isEqualTo("US");
	}
}
