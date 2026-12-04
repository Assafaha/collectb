package com.example.collectb.adc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.adc.service.IssuanceRecipientPolicy;
import com.example.collectb.adc.service.RecipientIneligibleException;
import com.example.collectb.adc.service.RecipientNotFoundException;

/** A-08: the ADC-side recipient check separates an unknown collector from an ineligible one. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class IssuanceRecipientIT {

	@Autowired
	private IssuanceRecipientPolicy recipients;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private MockMvc mockMvc;

	private UUID registerCollector() throws Exception {
		String email = "adc-checks-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Adc Checks", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isCreated());
		return jdbc.queryForObject("SELECT c.collector_id FROM collector c JOIN platform_user u ON u.user_id = c.user_id WHERE u.email = ?",
				UUID.class, email);
	}

	@Test
	void anEligibleCollectorIsAcceptedAnUnknownOneIsNotFoundAndASuspendedOneIsIneligible() throws Exception {
		UUID collectorId = registerCollector();
		recipients.requireEligible(collectorId);

		assertThatThrownBy(() -> recipients.requireEligible(UUID.randomUUID()))
				.isInstanceOf(RecipientNotFoundException.class);

		jdbc.update("UPDATE collector SET account_status = 'SUSPENDED' WHERE collector_id = ?", collectorId);
		assertThatThrownBy(() -> recipients.requireEligible(collectorId)).isInstanceOfSatisfying(
				RecipientIneligibleException.class, e -> assertThat(e.getReason()).isEqualTo("ACCOUNT_SUSPENDED"));

		jdbc.update("UPDATE collector SET account_status = 'ACTIVE', eligibility_status = 'INELIGIBLE' WHERE collector_id = ?",
				collectorId);
		assertThatThrownBy(() -> recipients.requireEligible(collectorId)).isInstanceOfSatisfying(
				RecipientIneligibleException.class, e -> assertThat(e.getReason()).isEqualTo("ELIGIBILITY_INELIGIBLE"));
	}
}
