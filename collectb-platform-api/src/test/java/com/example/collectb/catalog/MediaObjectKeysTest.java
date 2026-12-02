package com.example.collectb.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.example.collectb.catalog.service.InvalidMediaObjectKeyException;
import com.example.collectb.catalog.service.MediaObjectKeys;

class MediaObjectKeysTest {

	@Test
	void generatedKeysAreBrandScopedAndUnique() {
		UUID brand = UUID.randomUUID();
		String first = MediaObjectKeys.forBrand(brand, "card.png");
		String second = MediaObjectKeys.forBrand(brand, "card.png");

		assertThat(first).startsWith("brands/" + brand + "/media/").endsWith("/card.png").isNotEqualTo(second);
		assertThat(MediaObjectKeys.requireOwnedBy(brand, first)).isEqualTo(first);
	}

	@Test
	void keyOfAnotherBrandIsRejected() {
		String key = MediaObjectKeys.forBrand(UUID.randomUUID(), "card.png");

		assertThatThrownBy(() -> MediaObjectKeys.requireOwnedBy(UUID.randomUUID(), key))
				.isInstanceOf(InvalidMediaObjectKeyException.class).hasMessageContaining("does not belong");
	}

	@Test
	void windowsReservedAndTrailingDotNamesAreRejected() {
		UUID brand = UUID.randomUUID();
		for (String name : new String[] {"CON", "nul.png", "Aux.txt", "com1", "LPT9.x", "a.", "a..b"}) {
			assertThatThrownBy(() -> MediaObjectKeys.forBrand(brand, name)).as(name)
					.isInstanceOf(InvalidMediaObjectKeyException.class);
		}
		assertThat(MediaObjectKeys.forBrand(brand, "console.png")).endsWith("/console.png");
	}

	@Test
	void anUpperCaseObjectUuidIsRejectedSoAnObjectHasOneSpelling() {
		UUID brand = UUID.randomUUID();
		String key = MediaObjectKeys.forBrand(brand, "a.png");
		String[] parts = key.split("/");
		String upper = "brands/" + parts[1] + "/media/" + parts[3].toUpperCase() + "/a.png";

		assertThatThrownBy(() -> MediaObjectKeys.requireOwnedBy(brand, upper))
				.isInstanceOf(InvalidMediaObjectKeyException.class);
	}

	@Test
	void nullBrandOrKeyIsRejected() {
		UUID brand = UUID.randomUUID();

		assertThatThrownBy(() -> MediaObjectKeys.forBrand(null, "a.png"))
				.isInstanceOf(InvalidMediaObjectKeyException.class);
		assertThatThrownBy(() -> MediaObjectKeys.requireOwnedBy(brand, null))
				.isInstanceOf(InvalidMediaObjectKeyException.class);
	}
}
