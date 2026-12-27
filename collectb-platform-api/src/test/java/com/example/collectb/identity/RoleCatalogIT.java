package com.example.collectb.identity;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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

/** Creating roles in the global role catalog (POST /api/v1/roles) is platform-admin only. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class RoleCatalogIT {

	@Autowired
	private MockMvc mockMvc;

	private String login(String email) throws Exception {
		// Seed users share one development password; see docs/dev-seed-data.md.
		String response = mockMvc.perform(post("/api/v1/auth/login")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\": \"%s\", \"password\": \"abc123\"}".formatted(email)))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return response.split("\"accessToken\":\"")[1].split("\"")[0];
	}

	private static String body(String name, String type) {
		return "{\"roleName\": \"%s\", \"roleType\": \"%s\", \"description\": \"test\", \"privileged\": false}"
				.formatted(name, type);
	}

	private static String uniqueName() {
		return "TEST_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
	}

	@Test
	void platformAdminCreatesRoleAndItAppearsInCatalog() throws Exception {
		String token = login("admin@example.com");
		String name = uniqueName();
		mockMvc.perform(post("/api/v1/roles").header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON).content(body(name, "BRAND")))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.roleName").value(name))
				.andExpect(jsonPath("$.roleType").value("BRAND"))
				.andExpect(jsonPath("$.privileged").value(false));
		mockMvc.perform(get("/api/v1/roles").header("Authorization", "Bearer " + token))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[?(@.roleName=='%s')]".formatted(name)).isNotEmpty());
	}

	@Test
	void duplicateRoleNameIsRejected() throws Exception {
		String token = login("admin@example.com");
		mockMvc.perform(post("/api/v1/roles").header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON).content(body("COLLECTOR", "COLLECTOR")))
				.andExpect(status().isBadRequest());
	}

	@Test
	void invalidNameOrTypeIsRejected() throws Exception {
		String token = login("admin@example.com");
		mockMvc.perform(post("/api/v1/roles").header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON).content(body("bad name", "BRAND")))
				.andExpect(status().isBadRequest());
		mockMvc.perform(post("/api/v1/roles").header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON).content(body(uniqueName(), "")))
				.andExpect(status().isBadRequest());
	}

	@Test
	void brandAdminAndCollectorCannotCreateRoles() throws Exception {
		for (String email : new String[] {"breviewer2@example.com", "omri@example.com"}) {
			mockMvc.perform(post("/api/v1/roles").header("Authorization", "Bearer " + login(email))
							.contentType(MediaType.APPLICATION_JSON).content(body(uniqueName(), "BRAND")))
					.andExpect(status().isForbidden());
		}
	}
}
