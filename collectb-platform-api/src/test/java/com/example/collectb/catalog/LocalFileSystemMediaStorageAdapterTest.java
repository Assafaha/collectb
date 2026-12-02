package com.example.collectb.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

import com.example.collectb.catalog.service.InvalidMediaObjectKeyException;
import com.example.collectb.catalog.service.MediaChecksumAlgorithm;
import com.example.collectb.catalog.service.MediaObjectNotFoundException;
import com.example.collectb.catalog.service.StoredObject;

class LocalFileSystemMediaStorageAdapterTest {

	private static final byte[] CONTENT = "charizard holographic artwork".getBytes(StandardCharsets.UTF_8);

	@TempDir
	Path root;

	private LocalFileSystemMediaStorageAdapter adapter;
	private final UUID brand = UUID.randomUUID();
	private final UUID otherBrand = UUID.randomUUID();

	@BeforeEach
	void createAdapter() {
		MockEnvironment environment = new MockEnvironment();
		environment.setActiveProfiles("development");
		adapter = new LocalFileSystemMediaStorageAdapter(environment, root.toString());
	}

	@Test
	void storedObjectCanBeStatChecksummedAndFound() throws Exception {
		StoredObject stored = adapter.store(brand, "card.png", "image/png", new ByteArrayInputStream(CONTENT), 1024);

		assertThat(stored.objectKey()).startsWith("brands/" + brand + "/media/").endsWith("/card.png");
		assertThat(stored.sizeBytes()).isEqualTo(CONTENT.length);
		assertThat(stored.sha256()).isEqualTo(sha256(CONTENT));
		assertThat(adapter.exists(brand, stored.objectKey())).isTrue();
		assertThat(adapter.stat(brand, stored.objectKey())).get().satisfies(found -> {
			assertThat(found.sizeBytes()).isEqualTo(CONTENT.length);
			assertThat(found.sha256()).isNull();
		});
		assertThat(adapter.checksum(brand, stored.objectKey())).isEqualTo(sha256(CONTENT));
		assertThat(adapter.readUri(brand, stored.objectKey())).isEqualTo(stored.storageUri());
		assertThat(stored.storageUri()).isEqualTo(java.net.URI.create("local:/" + stored.objectKey()));
		assertThat(stored.storageUri().toString()).doesNotContain(root.toString().replace('\\', '/'));
		assertThat(Files.readAllBytes(root.resolve(stored.objectKey()))).isEqualTo(CONTENT);
	}

	@Test
	void checksumSupportsSha512() throws Exception {
		StoredObject stored = adapter.store(brand, "card.png", null, new ByteArrayInputStream(CONTENT), 1024);

		String sha512 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(CONTENT));
		assertThat(adapter.checksum(brand, stored.objectKey(), MediaChecksumAlgorithm.SHA_512)).isEqualTo(sha512);
		assertThat(MediaChecksumAlgorithm.fromHexDigest(sha512)).isEqualTo(MediaChecksumAlgorithm.SHA_512);
		assertThat(MediaChecksumAlgorithm.fromHexDigest(sha256(CONTENT).toUpperCase()))
				.isEqualTo(MediaChecksumAlgorithm.SHA_256);
		assertThatThrownBy(() -> MediaChecksumAlgorithm.fromHexDigest("abc123"))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> MediaChecksumAlgorithm.fromHexDigest("z".repeat(64)))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void resolveKeyOnlyRecognizesThisStoragesOwnUrisForTheBrand() {
		StoredObject stored = adapter.store(brand, "card.png", null, new ByteArrayInputStream(CONTENT), 1024);

		assertThat(adapter.resolveKey(brand, stored.storageUri())).contains(stored.objectKey());
		for (String external : new String[] {"https://cdn.example.com/a.png", "s3://bucket/a.png",
				"file:///etc/passwd", "local://host/" + stored.objectKey(), "local:" + stored.objectKey(),
				"local:/" + stored.objectKey() + "?x=1", "local:/" + stored.objectKey() + "#f"}) {
			assertThat(adapter.resolveKey(brand, java.net.URI.create(external))).as(external).isEmpty();
		}
		assertThat(adapter.resolveKey(brand, null)).isEmpty();
		assertThatThrownBy(() -> adapter.resolveKey(otherBrand, stored.storageUri()))
				.isInstanceOf(InvalidMediaObjectKeyException.class);
		assertThatThrownBy(() -> adapter.resolveKey(brand, java.net.URI.create("local:/../secret.txt")))
				.isInstanceOf(InvalidMediaObjectKeyException.class);
	}

	@Test
	void everyStoreGetsItsOwnServerGeneratedKey() {
		StoredObject first = adapter.store(brand, "card.png", null, new ByteArrayInputStream(CONTENT), 1024);
		StoredObject second = adapter.store(brand, "card.png", null, new ByteArrayInputStream(CONTENT), 1024);

		assertThat(first.objectKey()).isNotEqualTo(second.objectKey());
		assertThat(adapter.exists(brand, first.objectKey())).isTrue();
		assertThat(adapter.exists(brand, second.objectKey())).isTrue();
	}

	@Test
	void missingObjectIsAbsentAndChecksumFails() {
		String missing = "brands/" + brand + "/media/" + UUID.randomUUID() + "/missing.png";

		assertThat(adapter.exists(brand, missing)).isFalse();
		assertThat(adapter.stat(brand, missing)).isEmpty();
		assertThatThrownBy(() -> adapter.checksum(brand, missing)).isInstanceOf(MediaObjectNotFoundException.class);
	}

	@Test
	void contentOverTheLimitIsRejectedAndLeavesNoFile() throws Exception {
		InputStream tooBig = new ByteArrayInputStream(new byte[2048]);

		assertThatThrownBy(() -> adapter.store(brand, "big.bin", null, tooBig, 1024))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("maximum size");

		try (Stream<Path> files = Files.walk(root)) {
			assertThat(files.filter(Files::isRegularFile)).isEmpty();
		}
		// exactly at the limit is fine
		assertThat(adapter.store(brand, "ok.bin", null, new ByteArrayInputStream(new byte[1024]), 1024).sizeBytes())
				.isEqualTo(1024);
		assertThatThrownBy(() -> adapter.store(brand, "x.bin", null, new ByteArrayInputStream(CONTENT), 0))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void anotherBrandCannotReachTheObject() {
		StoredObject stored = adapter.store(brand, "card.png", null, new ByteArrayInputStream(CONTENT), 1024);
		String key = stored.objectKey();

		assertThatThrownBy(() -> adapter.exists(otherBrand, key)).isInstanceOf(InvalidMediaObjectKeyException.class);
		assertThatThrownBy(() -> adapter.stat(otherBrand, key)).isInstanceOf(InvalidMediaObjectKeyException.class);
		assertThatThrownBy(() -> adapter.checksum(otherBrand, key)).isInstanceOf(InvalidMediaObjectKeyException.class);
		assertThatThrownBy(() -> adapter.readUri(otherBrand, key)).isInstanceOf(InvalidMediaObjectKeyException.class);
	}

	@Test
	void traversalAndMalformedKeysAreRejected() throws Exception {
		Files.writeString(root.resolve("secret.txt"), "secret");
		String ok = "brands/" + brand + "/media/" + UUID.randomUUID() + "/a.png";
		List<String> bad = List.of("../secret.txt", "secret.txt", "/etc/passwd", "C:/Windows/win.ini",
				"brands/" + brand + "/../../secret.txt", "brands/" + brand + "/media/../../secret.txt",
				"brands/" + brand + "/media/" + UUID.randomUUID() + "/../../../secret.txt",
				"brands/" + brand + "/media/" + UUID.randomUUID() + "/..", ok.replace("/a.png", "\\a.png"),
				ok + "\u0000", ok + "/", "brands/" + brand + "/media/not-a-uuid/a.png", "", " ");

		for (String key : bad) {
			assertThatThrownBy(() -> adapter.exists(brand, key)).as("exists(%s)", key)
					.isInstanceOf(InvalidMediaObjectKeyException.class);
			assertThatThrownBy(() -> adapter.checksum(brand, key)).as("checksum(%s)", key)
					.isInstanceOf(InvalidMediaObjectKeyException.class);
		}
		assertThatThrownBy(() -> adapter.exists(brand, null)).isInstanceOf(InvalidMediaObjectKeyException.class);
	}

	@Test
	void badObjectNamesAreRejectedOnStore() {
		for (String name : new String[] {null, "", "../a.png", "a/b.png", "a\\b.png", ".hidden", "a..b.png",
				"name with space.png", "a".repeat(101), "a.", "CON", "nul.png", "Com1.txt", "LPT9"}) {
			assertThatThrownBy(() -> adapter.store(brand, name, null, new ByteArrayInputStream(CONTENT), 1024))
					.as("name '%s'", name).isInstanceOf(InvalidMediaObjectKeyException.class);
		}
	}

	@Test
	void anEmptyUploadIsRejectedAndLeavesNoFile() throws Exception {
		assertThatThrownBy(() -> adapter.store(brand, "empty.png", null, new ByteArrayInputStream(new byte[0]), 1024))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("empty");
		try (Stream<Path> files = Files.walk(root)) {
			assertThat(files.filter(Files::isRegularFile)).isEmpty();
		}
	}

	@Test
	void readUriRejectsMalformedKeys() {
		assertThatThrownBy(() -> adapter.readUri(brand, "../secret.txt")).isInstanceOf(InvalidMediaObjectKeyException.class);
		assertThatThrownBy(() -> adapter.readUri(brand, null)).isInstanceOf(InvalidMediaObjectKeyException.class);
	}

	@Test
	void aSymbolicLinkCannotEscapeTheStorageRoot() throws Exception {
		Path outside = Files.createTempDirectory("collectb-outside");
		try {
			UUID mediaId = UUID.randomUUID();
			Path brandDirectory = Files.createDirectories(root.resolve("brands").resolve(brand.toString()));
			try {
				Files.createSymbolicLink(brandDirectory.resolve("media"), outside);
			} catch (IOException | UnsupportedOperationException ex) {
				assumeTrue(false, "symbolic links are not available here: " + ex);
			}
			Files.createDirectories(outside.resolve(mediaId.toString()));
			Files.writeString(outside.resolve(mediaId.toString()).resolve("a.png"), "outside");
			String key = "brands/" + brand + "/media/" + mediaId + "/a.png";

			assertThat(adapter.exists(brand, key)).isFalse();
			assertThatThrownBy(() -> adapter.checksum(brand, key)).isInstanceOf(MediaObjectNotFoundException.class);
			try (Stream<Path> before = Files.list(outside)) {
				assertThat(before.count()).isEqualTo(1);
			}
			assertThatThrownBy(() -> adapter.store(brand, "x.png", null, new ByteArrayInputStream(CONTENT), 1024))
					.isInstanceOf(InvalidMediaObjectKeyException.class);
			// the rejected store created nothing outside the storage root (no new directory next to the planted one)
			try (Stream<Path> after = Files.list(outside)) {
				assertThat(after.count()).isEqualTo(1);
			}
		} finally {
			try (Stream<Path> files = Files.walk(outside)) {
				files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
			}
		}
	}

	@Test
	void adapterRefusesToStartOutsideDevelopmentOrInProduction() {
		for (String[] profiles : new String[][] {{}, {"staging"}, {"prod"}, {"production"}, {"development", "prod"},
				{"development", "production"}}) {
			MockEnvironment environment = new MockEnvironment();
			environment.setActiveProfiles(profiles);
			assertThatThrownBy(() -> new LocalFileSystemMediaStorageAdapter(environment, root.toString()))
					.isInstanceOf(IllegalStateException.class).hasMessageContaining("never Production");
		}
	}

	private static String sha256(byte[] bytes) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
	}
}
