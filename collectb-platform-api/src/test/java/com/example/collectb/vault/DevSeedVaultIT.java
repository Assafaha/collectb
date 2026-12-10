package com.example.collectb.vault;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.example.collectb.PostgresTestcontainerConfiguration;

/** R-14: the development seed gives the seeded collector a Vault (012-seed-adc-demo.xml). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class DevSeedVaultIT {

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	void theSeededCollectorSeesTheDemoAdcsThroughTheVaultApi() throws Exception {
		String login = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "omri@example.com", "password": "abc123"}
						"""))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		String token = login.split("\"accessToken\":\"")[1].split("\"")[0];

		mockMvc.perform(get("/api/v1/collectors/me/adcs").header("Authorization", "Bearer " + token))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totalItems").value(9))
				.andExpect(jsonPath("$.items[0].templateName").value("Gyarados"))
				.andExpect(jsonPath("$.items[0].issuanceStatus").value("PENDING_ISSUANCE"))
				.andExpect(jsonPath("$.items[1].templateName").value("Mew"))
				.andExpect(jsonPath("$.items[1].rarity").value("Secret Rare"))
				.andExpect(jsonPath("$.items[1].serial").value(3))
				.andExpect(jsonPath("$.items[1].issuanceStatus").value("ISSUED"));
	}

	@Test
	void everySeededSerialIsTakenInTheEditionPool() {
		assertThat(jdbc.queryForObject("""
				select count(*) from adc a join edition_serial s
				  on s.adc_id = a.adc_id and s.template_id = a.template_id and s.serial = a.serial
				where cast(a.adc_id as text) like '66666666-0000-0000-0000-%'
				  and s.status = case when a.issuance_status = 'ISSUED' then 'CONFIRMED' else 'RESERVED' end
				""", Integer.class)).isEqualTo(9);
	}
}
