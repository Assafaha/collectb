package com.example.collectb.catalog;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.catalog.service.MediaStoragePort;
import com.example.collectb.catalog.service.StoredObject;

/**
 * Media registration verifies, through the storage port, that the object exists in platform storage and that its
 * content matches the supplied checksum (CAT-05). Rejections are 400 with a clear message and register nothing.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class MediaAssetRegistrationIT {

	private static final String PASSWORD = "CatalogTest123!";
	private static final byte[] CONTENT = "charizard holographic artwork".getBytes(StandardCharsets.UTF_8);

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private MediaStoragePort mediaStorage;

	@Test
	void registersAnExistingObjectWithAMatchingSha256OrSha512() throws Exception {
		Brand brand = newBrand();
		StoredObject first = store(brand, "first.png");
		StoredObject second = store(brand, "second.png");

		register(brand, first.storageUri().toString(), first.sha256()).andExpect(status().isCreated())
				.andExpect(jsonPath("$.checksum").value(first.sha256()));
		register(brand, second.storageUri().toString(), digest("SHA-512")).andExpect(status().isCreated())
				.andExpect(jsonPath("$.checksum").value(digest("SHA-512")));
		// the checksum is accepted in upper case too and stored normalized
		StoredObject third = store(brand, "third.png");
		register(brand, third.storageUri().toString(), third.sha256().toUpperCase()).andExpect(status().isCreated())
				.andExpect(jsonPath("$.checksum").value(third.sha256()));
	}

	@Test
	void aChecksumThatDoesNotMatchTheObjectIsRejected() throws Exception {
		Brand brand = newBrand();
		StoredObject stored = store(brand, "card.png");
		String wrong256 = "0".repeat(64);
		String wrong512 = "0".repeat(128);

		register(brand, stored.storageUri().toString(), wrong256).andExpect(status().isBadRequest())
				.andExpect(content().string(containsString("checksum does not match")));
		register(brand, stored.storageUri().toString(), wrong512).andExpect(status().isBadRequest())
				.andExpect(content().string(containsString("checksum does not match")));
		assertNothingRegistered(brand);
	}

	@Test
	void anObjectThatDoesNotExistIsRejected() throws Exception {
		Brand brand = newBrand();
		String missing = "local:/brands/" + brand.id() + "/media/" + UUID.randomUUID() + "/missing.png";

		register(brand, missing, "a".repeat(64)).andExpect(status().isBadRequest())
				.andExpect(content().string(containsString("No object exists")));
		assertNothingRegistered(brand);
	}

	@Test
	void referencesOutsidePlatformStorageAreRejected() throws Exception {
		Brand brand = newBrand();

		for (String external : new String[] {"https://cdn.example.com/charizard.png",
				"s3://brand-assets/charizard.png", "file:///etc/passwd", "local://host/brands/x"}) {
			register(brand, external, "a".repeat(64)).andExpect(status().isBadRequest())
					.andExpect(content().string(containsString("upload the file first")));
		}
		assertNothingRegistered(brand);
	}

	@Test
	void anotherBrandsObjectCannotBeRegistered() throws Exception {
		Brand mine = newBrand();
		Brand other = newBrand();
		StoredObject theirs = store(other, "theirs.png");

		register(mine, theirs.storageUri().toString(), theirs.sha256()).andExpect(status().isBadRequest())
				.andExpect(content().string(containsString("does not belong to this brand")))
				.andExpect(content().string(not(containsString(other.id().toString()))));
		assertNothingRegistered(mine);
		assertNothingRegistered(other);
	}

	@Test
	void theDevelopmentAdapterCannotIssueUploadTickets() throws Exception {
		Brand brand = newBrand();

		mockMvc.perform(post("/api/v1/brands/" + brand.id() + "/media-assets/upload-url")
						.header("Authorization", "Bearer " + brand.editorToken())
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"fileName":"card.png","contentType":"image/png","sizeBytes":1024,"checksum":"%s"}
								""".formatted("a".repeat(64))))
				.andExpect(status().isNotImplemented())
				.andExpect(content().string(containsString("does not support direct uploads")));
	}

	@Test
	void theSameObjectCannotBeRegisteredTwice() throws Exception {
		Brand brand = newBrand();
		StoredObject stored = store(brand, "card.png");

		register(brand, stored.storageUri().toString(), stored.sha256()).andExpect(status().isCreated());
		register(brand, stored.storageUri().toString(), stored.sha256()).andExpect(status().isBadRequest())
				.andExpect(content().string(containsString("already registered")));
	}

	@Test
	void differentSpellingsOfOneObjectAreTheSameRegistration() throws Exception {
		Brand brand = newBrand();
		StoredObject stored = store(brand, "card.png");
		String canonical = stored.storageUri().toString();

		register(brand, canonical, stored.sha256()).andExpect(status().isCreated())
				.andExpect(jsonPath("$.storageUri").value(canonical));
		register(brand, canonical.replace("local:", "LOCAL:"), stored.sha256()).andExpect(status().isBadRequest())
				.andExpect(content().string(containsString("already registered")));
		register(brand, canonical.replace("/card.png", "/%63ard.png"), stored.sha256())
				.andExpect(status().isBadRequest()).andExpect(content().string(containsString("already registered")));
	}

	@Test
	void aDeclaredSizeThatDoesNotMatchTheObjectIsRejected() throws Exception {
		Brand brand = newBrand();
		StoredObject stored = store(brand, "card.png");

		register(brand, stored.storageUri().toString(), stored.sha256(), CONTENT.length + 1L)
				.andExpect(status().isBadRequest())
				.andExpect(content().string(containsString("fileSizeBytes does not match")));
		assertNothingRegistered(brand);
	}

	@Test
	void blankMalformedAndNonHttpsUrisAreRejected() throws Exception {
		Brand brand = newBrand();
		StoredObject stored = store(brand, "card.png");
		String uri = stored.storageUri().toString();

		register(brand, "", stored.sha256()).andExpect(status().isBadRequest())
				.andExpect(content().string(containsString("storageUri is required")));
		register(brand, "not a uri with spaces", stored.sha256()).andExpect(status().isBadRequest())
				.andExpect(content().string(containsString("storageUri must be a valid absolute URI")));
		mockMvc.perform(post("/api/v1/brands/" + brand.id() + "/media-assets")
						.header("Authorization", "Bearer " + brand.editorToken())
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"assetType":"ARTWORK","storageUri":"%s","cdnUri":"http://cdn.example.com/a.png",
								 "contentType":"image/png","checksum":"%s","fileSizeBytes":null}
								""".formatted(uri, stored.sha256())))
				.andExpect(status().isBadRequest())
				.andExpect(content().string(containsString("cdnUri must be an absolute HTTPS URI")));
		assertNothingRegistered(brand);
	}

	// ---- helpers ----------------------------------------------------------------------------------------

	private record Brand(UUID id, String editorToken) {
	}

	private StoredObject store(Brand brand, String name) {
		return mediaStorage.store(brand.id(), name, "image/png", new ByteArrayInputStream(CONTENT),
				MediaStoragePort.DEFAULT_MAX_UPLOAD_BYTES);
	}

	private static String digest(String algorithm) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance(algorithm).digest(CONTENT));
	}

	private ResultActions register(Brand brand, String storageUri, String checksum) throws Exception {
		return register(brand, storageUri, checksum, (long) CONTENT.length);
	}

	private ResultActions register(Brand brand, String storageUri, String checksum, long fileSize) throws Exception {
		return mockMvc.perform(post("/api/v1/brands/" + brand.id() + "/media-assets")
				.header("Authorization", "Bearer " + brand.editorToken())
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"assetType":"ARTWORK","storageUri":"%s","cdnUri":null,"contentType":"image/png",
						 "checksum":"%s","fileSizeBytes":%d}
						""".formatted(storageUri, checksum, fileSize)));
	}

	private void assertNothingRegistered(Brand brand) throws Exception {
		mockMvc.perform(get("/api/v1/brands/" + brand.id() + "/media-assets")
						.header("Authorization", "Bearer " + brand.editorToken()))
				.andExpect(status().isOk()).andExpect(content().json("[]"));
	}

	private Brand newBrand() throws Exception {
		String adminToken = login("padmin@example.com", "abc123");
		String code = "media-" + UUID.randomUUID().toString().substring(0, 8);
		String response = mockMvc.perform(post("/api/v1/brands")
						.header("Authorization", "Bearer " + adminToken)
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"brandCode":"%s","name":"%s","description":"Media registration test"}
								""".formatted(code, code)))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		String brandId = jsonId(response, "brandId");
		mockMvc.perform(patch("/api/v1/admin/brands/" + brandId + "/license-status")
						.header("Authorization", "Bearer " + adminToken)
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"licenseStatus\":\"ACTIVE\"}"))
				.andExpect(status().isOk());
		String email = "media-editor-" + UUID.randomUUID() + "@example.com";
		mockMvc.perform(post("/api/v1/auth/register")
						.contentType(MediaType.APPLICATION_JSON)
						.content("""
								{"email":"%s","displayName":"Media Test User","password":"%s"}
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

	private static String jsonId(String json, String property) {
		return json.split("\"" + property + "\":\"")[1].split("\"")[0];
	}
}
