package com.example.collectb.catalog;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.catalog.service.MediaStoragePort;

/** With no storage adapter configured, media registration fails closed (503) instead of accepting unverified media. */
@SpringBootTest(properties = "collectb.media.storage.type=none")
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class MediaAssetRegistrationWithoutStorageIT {

	private static final String PASSWORD = "CatalogTest123!";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectProvider<MediaStoragePort> mediaStorage;

	@Test
	void registrationFailsClosedWhenNoStorageAdapterIsConfigured() throws Exception {
		assertTrue(mediaStorage.getIfAvailable() == null, "no storage adapter must be configured in this test");
		String adminToken = login("padmin@example.com", "abc123");
		String code = "nostore-" + UUID.randomUUID().toString().substring(0, 8);
		String response = mockMvc.perform(post("/api/v1/brands")
						.header("Authorization", "Bearer " + adminToken)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"brandCode":"%s","name":"%s","description":"No storage test"}
								""".formatted(code, code)))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		String brandId = response.split("\"brandId\":\"")[1].split("\"")[0];
		mockMvc.perform(patch("/api/v1/admin/brands/" + brandId + "/license-status")
						.header("Authorization", "Bearer " + adminToken)
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"licenseStatus\":\"ACTIVE\"}"))
				.andExpect(status().isOk());
		String email = "nostore-editor-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"email":"%s","displayName":"No Storage User","password":"%s"}
								""".formatted(email, PASSWORD)))
				.andExpect(status().isCreated());
		mockMvc.perform(post("/api/v1/admin/brands/" + brandId + "/users")
						.header("Authorization", "Bearer " + adminToken)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"email":"%s","roleName":"BRAND_EDITOR"}
								""".formatted(email)))
				.andExpect(status().isCreated());
		String editorToken = login(email, PASSWORD);

		mockMvc.perform(post("/api/v1/brands/" + brandId + "/media-assets")
						.header("Authorization", "Bearer " + editorToken)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"assetType":"ARTWORK","storageUri":"s3://brand-assets/charizard.png","cdnUri":null,
								 "contentType":"image/png","checksum":"%s","fileSizeBytes":1024}
								""".formatted("a".repeat(64))))
				.andExpect(status().isServiceUnavailable())
				.andExpect(content().string(containsString("Media storage is not configured")));

		mockMvc.perform(post("/api/v1/brands/" + brandId + "/media-assets/upload-url")
						.header("Authorization", "Bearer " + editorToken)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"fileName":"card.png","contentType":"image/png","sizeBytes":1024,"checksum":"%s"}
								""".formatted("a".repeat(64))))
				.andExpect(status().isServiceUnavailable())
				.andExpect(content().string(containsString("Media storage is not configured")));
	}

	private String login(String email, String password) throws Exception {
		String response = mockMvc.perform(post("/api/v1/auth/login")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"email":"%s","password":"%s"}
								""".formatted(email, password)))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		return response.split("\"accessToken\":\"")[1].split("\"")[0];
	}
}
