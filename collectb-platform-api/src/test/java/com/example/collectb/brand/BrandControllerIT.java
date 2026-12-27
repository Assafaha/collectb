package com.example.collectb.brand;

import static org.hamcrest.Matchers.notNullValue;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.example.collectb.PostgresTestcontainerConfiguration;

/**
 * HTTP-level test for the Brand endpoints ({@code POST/GET /api/v1/brands}), exercising the
 * full stack: REST login (issuing a Bearer JWT with the seeded {@code padmin@example.com}
 * PLATFORM_ADMIN account) -&gt; brand creation authorized purely from the token's
 * {@code PLATFORM_BRAND:MANAGE} permission claim -&gt; public GET listing/lookup.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class BrandControllerIT {

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbc;

	private static final String[] INTERNAL_FIELDS = {"licenseStatus", "createdByUserId", "createdAt", "updatedAt"};

	private String createBrand() throws Exception {
		String brandCode = "brand-" + UUID.randomUUID().toString().substring(0, 8);
		String response = mockMvc.perform(post("/api/v1/brands")
						.header("Authorization", "Bearer " + adminAccessToken())
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"brandCode": "%s", "name": "%s", "description": "Test brand"}
								""".formatted(brandCode, brandCode + "-name")))
				.andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString();
		return response.split("\"brandId\":\"")[1].split("\"")[0];
	}

	/** A signed-in user holding only the given brand role, or the collector role they registered with. */
	private String userToken(String brandRole, String brandId) throws Exception {
		String email = "brand-user-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "displayName": "Brand User", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isCreated());
		if (brandRole != null) {
			jdbc.update("""
					UPDATE role_assignment SET role_id = (SELECT role_id FROM role WHERE role_name = ?),
							scope_type = 'BRAND', scope_id = ?
					WHERE user_id = (SELECT user_id FROM platform_user WHERE email = ?)
					""", brandRole, UUID.fromString(brandId), email);
		}
		String response = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email": "%s", "password": "Abc12345!"}
						""".formatted(email)))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return response.split("\"accessToken\":\"")[1].split("\"")[0];
	}

	private ResultActions getAs(String token, String path) throws Exception {
		return mockMvc.perform(get(path).header("Authorization", "Bearer " + token)).andExpect(status().isOk());
	}

	private static void assertPublicOnly(ResultActions result, String prefix) throws Exception {
		result.andExpect(jsonPath(prefix + ".name", notNullValue()));
		for (String field : INTERNAL_FIELDS) {
			result.andExpect(jsonPath(prefix + "." + field).doesNotExist());
		}
	}

	@Test
	void anonymousCallersGetOnlyThePublicFields() throws Exception {
		String brandId = createBrand();

		assertPublicOnly(mockMvc.perform(get("/api/v1/brands/" + brandId)).andExpect(status().isOk()), "$");
		ResultActions list = mockMvc.perform(get("/api/v1/brands")).andExpect(status().isOk())
				.andExpect(jsonPath("$[0].brandId", notNullValue()));
		for (String field : INTERNAL_FIELDS) {
			list.andExpect(jsonPath("$[*]." + field).isEmpty());
		}
	}

	@Test
	void internalDetailsAreOnlyForTheBrandsOwnMembersAndPlatformBrandAdmins() throws Exception {
		String ownBrand = createBrand();
		String otherBrand = createBrand();

		for (String role : new String[] {"BRAND_ADMIN", "BRAND_EDITOR", "BRAND_VIEWER"}) {
			String token = userToken(role, ownBrand);
			getAs(token, "/api/v1/brands/" + ownBrand).andExpect(jsonPath("$.licenseStatus").value("DRAFT"));
			assertPublicOnly(getAs(token, "/api/v1/brands/" + otherBrand), "$");
		}
		assertPublicOnly(getAs(userToken(null, null), "/api/v1/brands/" + ownBrand), "$");
		getAs(adminAccessToken(), "/api/v1/brands/" + otherBrand)
				.andExpect(jsonPath("$.licenseStatus").value("DRAFT"))
				.andExpect(jsonPath("$.createdByUserId", notNullValue()));
	}

	private String adminAccessToken() throws Exception {
		String loginBody = """
				{"email": "padmin@example.com", "password": "abc123"}
				""";
		String response = mockMvc.perform(post("/api/v1/auth/login")
						.contentType(MediaType.APPLICATION_JSON)
						.content(loginBody))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return response.split("\"accessToken\":\"")[1].split("\"")[0];
	}

	@Test
	void createBrand_asPlatformAdmin_thenListAndGet() throws Exception {
		String accessToken = adminAccessToken();
		String brandCode = "brand-" + UUID.randomUUID().toString().substring(0, 8);
		String createBody = """
				{"brandCode": "%s", "name": "%s", "description": "Test brand"}
				""".formatted(brandCode, brandCode + "-name");

		String createResponse = mockMvc.perform(post("/api/v1/brands")
						.header("Authorization", "Bearer " + accessToken)
						.contentType(MediaType.APPLICATION_JSON)
						.content(createBody))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.brandId", notNullValue()))
				.andExpect(jsonPath("$.brandCode").value(brandCode))
				.andExpect(jsonPath("$.licenseStatus").value("DRAFT"))
				.andReturn().getResponse().getContentAsString();

		String brandId = createResponse.split("\"brandId\":\"")[1].split("\"")[0];

		mockMvc.perform(get("/api/v1/brands"))
				.andExpect(status().isOk());

		mockMvc.perform(get("/api/v1/brands/" + brandId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.brandCode").value(brandCode));
	}

	@Test
	void createBrand_withoutPermission_isForbidden() throws Exception {
		String email = "collector-" + UUID.randomUUID() + "@example.com";
		String registerBody = """
				{"email": "%s", "displayName": "Collector", "password": "Abc12345!"}
				""".formatted(email);
		String registerResponse = mockMvc.perform(post("/api/v1/auth/register")
						.contentType(MediaType.APPLICATION_JSON)
						.content(registerBody))
				.andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString();
		String accessToken = registerResponse.split("\"accessToken\":\"")[1].split("\"")[0];

		String createBody = """
				{"brandCode": "forbidden-brand", "name": "Forbidden Brand"}
				""";

		mockMvc.perform(post("/api/v1/brands")
						.header("Authorization", "Bearer " + accessToken)
						.contentType(MediaType.APPLICATION_JSON)
						.content(createBody))
				.andExpect(status().isForbidden());
	}

	@Test
	void getBrand_withUnknownId_returnsNotFound() throws Exception {
		mockMvc.perform(get("/api/v1/brands/" + UUID.randomUUID()))
				.andExpect(status().isNotFound());
	}
}
