package com.example.collectb.adc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;

import com.example.collectb.adc.service.PackDrawSeal;
import com.example.collectb.adc.service.PackIntegrityException;
import com.example.collectb.adc.service.PackSealProperties;

/** PK-23: the keyed seal on a pack's contents and draw record, and the keys it needs to start. */
class PackDrawSealTest {

	private static final String KEY = key(1);
	private static final PackDrawSeal SEAL = seal("k1", Map.of("k1", KEY), null);

	private static String key(int fill) {
		byte[] bytes = new byte[32];
		Arrays.fill(bytes, (byte) fill);
		return Base64.getEncoder().encodeToString(bytes);
	}

	private static PackDrawSeal seal(String active, Map<String, String> keys, String devKeyFile, String... profiles) {
		MockEnvironment environment = new MockEnvironment();
		environment.setActiveProfiles(profiles);
		return new PackDrawSeal(new PackSealProperties(active, keys, devKeyFile), environment);
	}

	private static UUID id(int n) {
		return new UUID(0, n);
	}

	private static PackDrawSeal.Contents contents() {
		byte[] seed = new byte[32];
		Arrays.fill(seed, (byte) 7);
		return new PackDrawSeal.Contents(id(1), id(2), id(3), id(7), id(8), "alg", seed, "{\"in\":1}", List.of(id(4)),
				List.of(new PackDrawSeal.Item(1, id(5), id(6), 42)));
	}

	@Test
	void theEncodingIsFixed() {
		PackDrawSeal.Tag tag = SEAL.seal(contents());

		assertThat(tag.keyId()).isEqualTo("k1");
		assertThat(HexFormat.of().formatHex(tag.mac()))
				.isEqualTo("4accb26e2dd11dc25a64e7c3942210c35f61421928378e99ed25449fe40e6b6d");
		assertThat(SEAL.matches(contents(), tag)).isTrue();
	}

	@Test
	void everyFieldIsCovered() {
		PackDrawSeal.Contents c = contents();
		PackDrawSeal.Tag tag = SEAL.seal(c);
		List<PackDrawSeal.Contents> changed = List.of(
				new PackDrawSeal.Contents(c.packId(), c.packDefinitionId(), c.brandId(), id(9), c.buyerCollectorId(),
						c.algorithm(), c.seed(), c.input(), c.skipped(), c.items()),
				new PackDrawSeal.Contents(c.packId(), c.packDefinitionId(), c.brandId(), c.orderId(), id(9),
						c.algorithm(), c.seed(), c.input(), c.skipped(), c.items()),
				new PackDrawSeal.Contents(id(9), c.packDefinitionId(), c.brandId(), c.orderId(), c.buyerCollectorId(), c.algorithm(), c.seed(),
						c.input(), c.skipped(), c.items()),
				new PackDrawSeal.Contents(c.packId(), id(9), c.brandId(), c.orderId(), c.buyerCollectorId(), c.algorithm(), c.seed(), c.input(),
						c.skipped(), c.items()),
				new PackDrawSeal.Contents(c.packId(), c.packDefinitionId(), id(9), c.orderId(), c.buyerCollectorId(), c.algorithm(), c.seed(),
						c.input(), c.skipped(), c.items()),
				new PackDrawSeal.Contents(c.packId(), c.packDefinitionId(), c.brandId(), c.orderId(), c.buyerCollectorId(), "other", c.seed(),
						c.input(), c.skipped(), c.items()),
				new PackDrawSeal.Contents(c.packId(), c.packDefinitionId(), c.brandId(), c.orderId(), c.buyerCollectorId(), c.algorithm(), new byte[32],
						c.input(), c.skipped(), c.items()),
				new PackDrawSeal.Contents(c.packId(), c.packDefinitionId(), c.brandId(), c.orderId(), c.buyerCollectorId(), c.algorithm(), c.seed(),
						"{\"in\":2}", c.skipped(), c.items()),
				new PackDrawSeal.Contents(c.packId(), c.packDefinitionId(), c.brandId(), c.orderId(), c.buyerCollectorId(), c.algorithm(), c.seed(),
						c.input(), List.of(), c.items()),
				with(c, new PackDrawSeal.Item(2, id(5), id(6), 42)), with(c, new PackDrawSeal.Item(1, id(9), id(6), 42)),
				with(c, new PackDrawSeal.Item(1, id(5), id(9), 42)), with(c, new PackDrawSeal.Item(1, id(5), id(6), 43)));

		assertThat(changed).allSatisfy(other -> assertThat(SEAL.matches(other, tag)).isFalse());
	}

	private static PackDrawSeal.Contents with(PackDrawSeal.Contents c, PackDrawSeal.Item item) {
		return new PackDrawSeal.Contents(c.packId(), c.packDefinitionId(), c.brandId(), c.orderId(), c.buyerCollectorId(), c.algorithm(), c.seed(),
				c.input(), c.skipped(), List.of(item));
	}

	@Test
	void anOlderKeyStillVerifiesAfterRotationAndAnUnknownOneDoesNot() {
		PackDrawSeal.Tag old = SEAL.seal(contents());
		PackDrawSeal rotated = seal("k2", Map.of("k1", KEY, "k2", key(2)), null);

		assertThat(rotated.seal(contents()).keyId()).isEqualTo("k2");
		assertThat(rotated.matches(contents(), old)).isTrue();
		assertThatThrownBy(() -> seal("k2", Map.of("k2", key(2)), null).matches(contents(), old))
				.isInstanceOfSatisfying(PackIntegrityException.class,
						ex -> assertThat(ex.reason()).isEqualTo(PackIntegrityException.Reason.UNKNOWN_KEY));
	}

	@Test
	void refusesToStartWithoutAUsableKey() {
		assertThatThrownBy(() -> seal(null, null, null)).hasMessageContaining("No pack seal key");
		assertThatThrownBy(() -> seal("k2", Map.of("k1", KEY), null)).hasMessageContaining("No pack seal key");
		assertThatThrownBy(() -> seal(null, Map.of("k1", KEY), null)).hasMessageContaining("No pack seal key");
		assertThatThrownBy(() -> seal("k1", Map.of("k1", "c2hvcnQ="), null)).hasMessageContaining("shorter");
		assertThatThrownBy(() -> seal("k1", Map.of("k1", "not base64!"), null)).hasMessageContaining("not base64")
				.hasNoCause();
		assertThatThrownBy(() -> seal("K 1", Map.of("K 1", KEY), null)).hasMessageContaining("key id");
	}

	@Test
	void productionRefusesAGeneratedKeyFile(@TempDir Path dir) {
		for (String profile : List.of("prod", "production")) {
			assertThatThrownBy(() -> seal(null, null, dir.resolve("key").toString(), profile))
					.hasMessageContaining("dev-key-file");
		}
		assertThat(dir).isEmptyDirectory();
		assertThat(seal("k1", Map.of("k1", KEY), null, "prod").seal(contents()).keyId()).isEqualTo("k1");
	}

	@Test
	void aKeyFileAndRealKeysTogetherAreRefused(@TempDir Path dir) {
		String file = dir.resolve("key").toString();

		assertThatThrownBy(() -> seal("k1", Map.of("k1", KEY), file)).hasMessageContaining("not both");
		assertThatThrownBy(() -> seal("k1", null, file)).hasMessageContaining("not both");
		assertThat(dir).isEmptyDirectory();
	}

	@Test
	void productionKeysBindFromEnvironmentVariables() {
		new ApplicationContextRunner().withUserConfiguration(PackDrawSeal.class).withInitializer(context -> {
			context.getEnvironment().setActiveProfiles("production");
			context.getEnvironment().getPropertySources()
					.addFirst(new SystemEnvironmentPropertySource("test-systemEnvironment",
							Map.of("COLLECTB_ADC_PACKSEAL_ACTIVEKEYID", "k1", "COLLECTB_ADC_PACKSEAL_KEYS_K1", KEY)));
		}).run(context -> {
			assertThat(context).hasNotFailed();
			assertThat(context.getBean(PackDrawSeal.class).seal(contents())).satisfies(tag -> {
				assertThat(tag.keyId()).isEqualTo("k1");
				assertThat(tag.mac()).isEqualTo(SEAL.seal(contents()).mac());
			});
		});
	}

	@Test
	void theDevelopmentKeyIsGeneratedOnceAndReused(@TempDir Path dir) throws Exception {
		Path file = dir.resolve("sub/pack-seal.key");
		PackDrawSeal first = seal(null, null, file.toString(), "development");
		String generated = Files.readString(file);
		PackDrawSeal second = seal(null, null, file.toString(), "development");

		assertThat(Base64.getDecoder().decode(generated)).hasSize(32);
		assertThat(Files.readString(file)).isEqualTo(generated);
		assertThat(second.matches(contents(), first.seal(contents()))).isTrue();
		assertThat(first.seal(contents()).keyId()).isEqualTo("dev");
		try (var files = Files.list(file.getParent())) {
			assertThat(files).containsExactly(file);
		}
	}
}
