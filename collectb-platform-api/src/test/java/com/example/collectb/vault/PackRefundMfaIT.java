package com.example.collectb.vault;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import com.example.collectb.PostgresTestcontainerConfiguration;

/** PK-35: outside the development bypass, a refund needs MFA, which a password login does not give. */
@SpringBootTest(properties = { "collectb.catalog.allow-development-mfa-bypass=false", "collectb.pack-mint.enabled=true",
		"collectb.pack-mint.interval=PT24H", "collectb.pack-transfer.enabled=false",
		"collectb.pack-burn.enabled=false" })
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class PackRefundMfaIT {

	@Autowired
	private MockMvc mockMvc;

	@Test
	void anAdministratorWithoutMfaIsRefused() throws Exception {
		String response = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "padmin@example.com", "password": "abc123"}
						"""))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		String token = response.split("\"accessToken\":\"")[1].split("\"")[0];

		mockMvc.perform(post("/api/v1/admin/packs/" + UUID.randomUUID() + "/refund")
				.header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
				.content("{\"reason\":\"test\"}"))
				.andExpect(status().isForbidden());
	}

	@Test
	void retryingOrReleasingAMintNeedsMfaToo() throws Exception {
		String response = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "padmin@example.com", "password": "abc123"}
						"""))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		String token = response.split("\"accessToken\":\"")[1].split("\"")[0];

		for (String action : new String[] { "retry", "release" }) {
			mockMvc.perform(post("/api/v1/admin/packs/" + UUID.randomUUID() + "/mint/" + action)
					.header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
					.content("{\"attempt\":1,\"reason\":\"test\"}"))
					.andExpect(status().isForbidden());
		}
	}

	@Test
	void aPayoutNeedsMfaToo() throws Exception {
		String response = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "padmin@example.com", "password": "abc123"}
						"""))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		String token = response.split("\"accessToken\":\"")[1].split("\"")[0];

		mockMvc.perform(post("/api/v1/admin/brands/" + UUID.randomUUID() + "/payouts")
				.header("Authorization", "Bearer " + token).header("Idempotency-Key", "no-mfa"))
				.andExpect(status().isForbidden());
	}
}
