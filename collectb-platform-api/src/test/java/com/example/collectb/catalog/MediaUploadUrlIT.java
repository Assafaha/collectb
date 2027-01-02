package com.example.collectb.catalog;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.InputStream;
import java.net.URI;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.catalog.service.MediaChecksumAlgorithm;
import com.example.collectb.catalog.service.MediaObjectKeys;
import com.example.collectb.catalog.service.MediaStoragePort;
import com.example.collectb.catalog.service.MediaUploadTicket;
import com.example.collectb.catalog.service.StoredObject;

/**
 * The upload-ticket endpoint validates the request, applies the same brand-scoped permission as registration, and
 * always asks storage for a key of the brand in the URL. A stub storage stands in for S3.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({PostgresTestcontainerConfiguration.class, MediaUploadUrlIT.StubStorage.class})
class MediaUploadUrlIT {

	private static final String PASSWORD = "CatalogTest123!";
	private static final String SHA256 = "a".repeat(64);

	@Autowired
	private MockMvc mockMvc;

	@Test
	void anEditorGetsATicketForTheirOwnBrand() throws Exception {
		Brand brand = newBrand();

		ticket(brand, brand.id(), "card.png", "image/png", 1024L, SHA256)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.objectKey").value(org.hamcrest.Matchers.startsWith("brands/" + brand.id() + "/")))
				.andExpect(jsonPath("$.method").value("PUT"))
				.andExpect(jsonPath("$.uploadUrl").value("https://upload.example.test/signed"))
				.andExpect(jsonPath("$.requiredHeaders.content-type").value("image/png"))
				.andExpect(jsonPath("$.storageUri").value(org.hamcrest.Matchers.startsWith("stub:/brands/" + brand.id())));
		// an upper-case checksum is accepted and passed on normalized
		ticket(brand, brand.id(), "card.png", "IMAGE/PNG", 1024L, SHA256.toUpperCase()).andExpect(status().isOk());
	}

	@Test
	void anotherBrandsEditorCannotGetATicket() throws Exception {
		Brand mine = newBrand();
		Brand other = newBrand();

		ticket(mine, other.id(), "card.png", "image/png", 1024L, SHA256).andExpect(status().isForbidden());
	}

	@Test
	void invalidRequestsAreRejectedWithAClearMessage() throws Exception {
		Brand brand = newBrand();

		ticket(brand, brand.id(), "card.png", "text/html", 1024L, SHA256).andExpect(status().isBadRequest())
				.andExpect(content().string(containsString("contentType must be one of")));
		ticket(brand, brand.id(), "card.png", "image/svg+xml", 1024L, SHA256).andExpect(status().isBadRequest());
		ticket(brand, brand.id(), "card.png", "image/png", 0L, SHA256).andExpect(status().isBadRequest())
				.andExpect(content().string(containsString("sizeBytes must be between")));
		ticket(brand, brand.id(), "card.png", "image/png", MediaStoragePort.DEFAULT_MAX_UPLOAD_BYTES + 1, SHA256)
				.andExpect(status().isBadRequest());
		ticket(brand, brand.id(), "card.png", "image/png", null, SHA256).andExpect(status().isBadRequest());
		ticket(brand, brand.id(), "card.png", "image/png", 1024L, "not-a-digest").andExpect(status().isBadRequest())
				.andExpect(content().string(containsString("SHA-256")));
		ticket(brand, brand.id(), "card.png", "image/png", 1024L, "a".repeat(128)).andExpect(status().isBadRequest());
		ticket(brand, brand.id(), "", "image/png", 1024L, SHA256).andExpect(status().isBadRequest());
		ticket(brand, brand.id(), "../card.png", "image/png", 1024L, SHA256).andExpect(status().isBadRequest());
	}

	// ---- stub storage -----------------------------------------------------------------------------------

	@TestConfiguration
	static class StubStorage {

		@Bean
		@Primary
		MediaStoragePort stubMediaStorage() {
			return new MediaStoragePort() {
				@Override
				public StoredObject store(UUID brandId, String objectName, String contentType, InputStream content,
						long maxBytes) {
					throw new UnsupportedOperationException();
				}

				@Override
				public Optional<StoredObject> stat(UUID brandId, String objectKey) {
					return Optional.empty();
				}

				@Override
				public String checksum(UUID brandId, String objectKey, MediaChecksumAlgorithm algorithm) {
					throw new UnsupportedOperationException();
				}

				@Override
				public Optional<String> resolveKey(UUID brandId, URI storageUri) {
					return Optional.empty();
				}

				@Override
				public URI readUri(UUID brandId, String objectKey) {
					return URI.create("stub:/" + objectKey);
				}

				@Override
				public MediaUploadTicket createUpload(UUID brandId, String objectName, String contentType,
						long contentLength, String sha256Hex) {
					String key = MediaObjectKeys.forBrand(brandId, objectName);
					return new MediaUploadTicket(key, URI.create("stub:/" + key), null,
							URI.create("https://upload.example.test/signed"), "PUT",
							Map.of("content-type", contentType), Instant.now().plusSeconds(600));
				}
			};
		}
	}

	// ---- helpers ----------------------------------------------------------------------------------------

	private record Brand(UUID id, String editorToken) {
	}

	private ResultActions ticket(Brand caller, UUID urlBrandId, String fileName, String contentType, Long size,
			String checksum) throws Exception {
		return mockMvc.perform(post("/api/v1/brands/" + urlBrandId + "/media-assets/upload-url")
				.header("Authorization", "Bearer " + caller.editorToken())
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"fileName":"%s","contentType":"%s","sizeBytes":%s,"checksum":"%s"}
						""".formatted(fileName, contentType, size, checksum)));
	}

	private Brand newBrand() throws Exception {
		String adminToken = login("padmin@example.com", "abc123");
		String code = "upload-" + UUID.randomUUID().toString().substring(0, 8);
		String response = mockMvc.perform(post("/api/v1/brands")
						.header("Authorization", "Bearer " + adminToken)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"brandCode":"%s","name":"%s","description":"Upload ticket test"}
								""".formatted(code, code)))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		String brandId = response.split("\"brandId\":\"")[1].split("\"")[0];
		mockMvc.perform(patch("/api/v1/admin/brands/" + brandId + "/license-status")
						.header("Authorization", "Bearer " + adminToken)
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"licenseStatus\":\"ACTIVE\"}"))
				.andExpect(status().isOk());
		String email = "upload-editor-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"email":"%s","displayName":"Upload Test User","password":"%s"}
								""".formatted(email, PASSWORD)))
				.andExpect(status().isCreated());
		mockMvc.perform(post("/api/v1/admin/brands/" + brandId + "/users")
						.header("Authorization", "Bearer " + adminToken)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"email":"%s","roleName":"BRAND_EDITOR"}
								""".formatted(email)))
				.andExpect(status().isCreated());
		return new Brand(UUID.fromString(brandId), login(email, PASSWORD));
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
