package com.example.collectb.catalog;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.InputStream;
import java.net.URI;
import java.time.Instant;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.catalog.service.MediaChecksumAlgorithm;
import com.example.collectb.catalog.service.MediaDownloadUrl;
import com.example.collectb.catalog.service.MediaStoragePort;
import com.example.collectb.catalog.service.MediaUploadTicket;
import com.example.collectb.catalog.service.StoredObject;

/**
 * The viewing-URL endpoint is brand-scoped like the media list: a member sees only their brand's assets, an unknown
 * or other-brand asset is a 404, and storage without viewing support answers 501. A stub storage stands in for S3.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import({PostgresTestcontainerConfiguration.class, MediaContentUrlIT.StubStorage.class})
class MediaContentUrlIT {

	private static final String PASSWORD = "CatalogTest123!";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	void aBrandMemberGetsAShortLivedUrlForTheirAsset() throws Exception {
		Brand brand = newBrand();
		UUID asset = insertAsset(brand.id(), "stub:/brands/" + brand.id() + "/media/" + UUID.randomUUID() + "/card.png");

		contentUrl(brand, brand.id(), asset).andExpect(status().isOk())
				.andExpect(jsonPath("$.url").value(org.hamcrest.Matchers.startsWith("https://download.example.test/")))
				.andExpect(jsonPath("$.expiresAt").isNotEmpty())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
						.string("Cache-Control", "no-store"));
	}

	@Test
	void anotherBrandCannotReadTheAssetByEitherRoute() throws Exception {
		Brand mine = newBrand();
		Brand other = newBrand();
		UUID asset = insertAsset(mine.id(), "stub:/brands/" + mine.id() + "/media/" + UUID.randomUUID() + "/card.png");

		contentUrl(other, mine.id(), asset).andExpect(status().isForbidden());
		contentUrl(other, other.id(), asset).andExpect(status().isNotFound());
		contentUrl(mine, mine.id(), UUID.randomUUID()).andExpect(status().isNotFound());
	}

	@Test
	void anExternalReferenceHasNoViewingUrlAndAnonymousCallsAreRejected() throws Exception {
		Brand brand = newBrand();
		UUID external = insertAsset(brand.id(), "https://cdn.example.test/card.png");

		contentUrl(brand, brand.id(), external).andExpect(status().isNotImplemented());
		mockMvc.perform(get("/api/v1/brands/" + brand.id() + "/media-assets/" + external + "/content-url"))
				.andExpect(status().isUnauthorized());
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
					return "stub".equals(storageUri.getScheme()) ? Optional.of(storageUri.getPath().substring(1))
							: Optional.empty();
				}

				@Override
				public URI readUri(UUID brandId, String objectKey) {
					return URI.create("stub:/" + objectKey);
				}

				@Override
				public MediaUploadTicket createUpload(UUID brandId, String objectName, String contentType,
						long contentLength, String sha256Hex) {
					throw new UnsupportedOperationException();
				}

				@Override
				public MediaDownloadUrl createDownload(UUID brandId, String objectKey) {
					return new MediaDownloadUrl(URI.create("https://download.example.test/" + objectKey),
							Instant.now().plusSeconds(600));
				}
			};
		}
	}

	// ---- helpers ----------------------------------------------------------------------------------------

	private record Brand(UUID id, String editorToken) {
	}

	private UUID insertAsset(UUID brandId, String storageUri) {
		UUID id = UUID.randomUUID();
		jdbc.update("insert into media_asset (media_asset_id, brand_id, asset_type, storage_uri, checksum, created_at) "
				+ "values (?, ?, 'ARTWORK', ?, ?, now())", id, brandId, storageUri, "a".repeat(64));
		return id;
	}

	private ResultActions contentUrl(Brand caller, UUID urlBrandId, UUID assetId) throws Exception {
		return mockMvc.perform(get("/api/v1/brands/" + urlBrandId + "/media-assets/" + assetId + "/content-url")
				.header("Authorization", "Bearer " + caller.editorToken()));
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
