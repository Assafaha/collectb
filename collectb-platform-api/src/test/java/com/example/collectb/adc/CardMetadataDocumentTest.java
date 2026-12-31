package com.example.collectb.adc;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.example.collectb.adc.service.CardMetadataDocument;
import com.example.collectb.adc.service.CardTemplateFactsPort.Facts;

/** CAT-09: the file of one card holds the NFT fields and the facts the issuance hash covers, and nothing private. */
class CardMetadataDocumentTest {

	private static final UUID ADC = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
	private static final UUID BRAND = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002");
	private static final UUID TEMPLATE = UUID.fromString("cccccccc-0000-0000-0000-000000000003");

	private static Facts facts(String collectionDescription, String image, Map<String, String> traits) {
		return new Facts(TEMPLATE, BRAND, "Base Set", collectionDescription, "Charizard", "Holo Rare", 1000, traits, image);
	}

	private static String text(Facts facts, long serial) {
		return new String(CardMetadataDocument.build(facts, ADC, serial), StandardCharsets.UTF_8);
	}

	@Test
	void theFileIsExactlyTheCanonicalDocument() {
		String file = text(facts("The first set.", "https://cdn.example.com/c.png", Map.of("Type", "Fire", "HP", "120")), 42);

		assertThat(file).isEqualTo("{\"attributes\":[{\"trait_type\":\"Rarity\",\"value\":\"Holo Rare\"},"
				+ "{\"display_type\":\"number\",\"trait_type\":\"Serial\",\"value\":42},"
				+ "{\"display_type\":\"number\",\"trait_type\":\"Edition size\",\"value\":1000},"
				+ "{\"trait_type\":\"Collection\",\"value\":\"Base Set\"},"
				+ "{\"trait_type\":\"HP\",\"value\":\"120\"},{\"trait_type\":\"Type\",\"value\":\"Fire\"}],"
				+ "\"collectb\":{\"adcId\":\"" + ADC + "\",\"brandId\":\"" + BRAND + "\",\"hashVersion\":1,\"serial\":42,"
				+ "\"templateId\":\"" + TEMPLATE + "\"},\"description\":\"The first set.\","
				+ "\"image\":\"https://cdn.example.com/c.png\",\"name\":\"Charizard #42\"}");
	}

	@Test
	void theSameInputGivesTheSameBytes() {
		assertThat(CardMetadataDocument.build(facts("d", "https://x/y.png", Map.of("a", "b")), ADC, 7))
				.isEqualTo(CardMetadataDocument.build(facts("d", "https://x/y.png", Map.of("a", "b")), ADC, 7));
	}

	@Test
	void withoutACollectionDescriptionItIsNamedAfterTheCardAndTheCollection() {
		assertThat(text(facts(null, null, null), 1)).contains("\"description\":\"Charizard from Base Set\"");
		assertThat(text(facts("  ", null, null), 1)).contains("\"description\":\"Charizard from Base Set\"");
	}

	@Test
	void withoutArtworkThereIsNoImageField() {
		assertThat(text(facts("d", null, null), 1)).doesNotContain("\"image\"");
	}

	@Test
	void theFileNamesNoOwnerWalletSaltOrCollector() {
		String file = text(facts("d", "https://x/y.png", Map.of("Type", "Fire")), 3).toLowerCase();

		assertThat(file).doesNotContain("salt", "owner", "wallet", "collector", "email", "price");
	}
}
