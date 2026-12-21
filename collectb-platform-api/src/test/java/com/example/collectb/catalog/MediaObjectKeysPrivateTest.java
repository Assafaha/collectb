package com.example.collectb.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.example.collectb.catalog.service.InvalidMediaObjectKeyException;
import com.example.collectb.catalog.service.MediaObjectKeys;

/** CAT-09: the private area of a brand holds the platform's own files, apart from the media assets. */
class MediaObjectKeysPrivateTest {

	private static final UUID BRAND = UUID.randomUUID();
	private static final UUID OTHER = UUID.randomUUID();

	@Test
	void aPrivateKeyIsTheBrandsOwnAndRandom() {
		String first = MediaObjectKeys.forBrandPrivate(BRAND, "card.json");
		String second = MediaObjectKeys.forBrandPrivate(BRAND, "card.json");

		assertThat(first).startsWith("brands/" + BRAND + "/private/").endsWith("/card.json").isNotEqualTo(second);
		assertThat(MediaObjectKeys.requireOwnedByPrivate(BRAND, first)).isEqualTo(first);
	}

	@Test
	void anotherBrandsPrivateKeyIsRefused() {
		String key = MediaObjectKeys.forBrandPrivate(BRAND, "card.json");

		assertThatThrownBy(() -> MediaObjectKeys.requireOwnedByPrivate(OTHER, key))
				.isInstanceOf(InvalidMediaObjectKeyException.class);
	}

	@Test
	void aPrivateKeyIsNeverAMediaKeyAndTheOtherWayRound() {
		String privateKey = MediaObjectKeys.forBrandPrivate(BRAND, "card.json");
		String mediaKey = MediaObjectKeys.forBrand(BRAND, "card.png");

		assertThatThrownBy(() -> MediaObjectKeys.requireOwnedBy(BRAND, privateKey))
				.isInstanceOf(InvalidMediaObjectKeyException.class);
		assertThatThrownBy(() -> MediaObjectKeys.requireOwnedByPrivate(BRAND, mediaKey))
				.isInstanceOf(InvalidMediaObjectKeyException.class);
	}
}
