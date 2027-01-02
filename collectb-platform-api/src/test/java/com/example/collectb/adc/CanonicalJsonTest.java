package com.example.collectb.adc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.example.collectb.adc.service.CanonicalJson;

/** CAT-09: the canonical JSON the metadata files and their hashes rest on (RFC 8785 for the values we use). */
class CanonicalJsonTest {

	private static String json(Object value) {
		return new String(CanonicalJson.toBytes(value), StandardCharsets.UTF_8);
	}

	@Test
	void keysAreSortedByUtf16CodeUnitNotByCodePoint() {
		Map<String, Object> map = new LinkedHashMap<>();
		map.put("\uD83D\uDE00", 1); // U+1F600, code units D83D DE00
		map.put("\uFB33", 2); // U+FB33 sorts after D83D by code unit, before it by code point
		map.put("b", 3);
		map.put("a", 4);
		map.put("\u20AC", 5);

		assertThat(json(map)).isEqualTo("{\"a\":4,\"b\":3,\"\u20AC\":5,\"\uD83D\uDE00\":1,\"\uFB33\":2}");
	}

	@Test
	void arraysKeepTheirOrderAndNestedObjectsAreSortedToo() {
		Map<String, Object> inner = new LinkedHashMap<>();
		inner.put("z", List.of(3, 1, 2));
		inner.put("a", true);

		assertThat(json(Map.of("k", List.of(inner, "x", 9L)))).isEqualTo("{\"k\":[{\"a\":true,\"z\":[3,1,2]},\"x\",9]}");
	}

	@Test
	void stringsAreEscapedAsTheRfcSays() {
		assertThat(json("a\"b\\c\b\f\n\r\t\u0001\u001f/\u007f\u00e9\u2028"))
				.isEqualTo("\"a\\\"b\\\\c\\b\\f\\n\\r\\t\\u0001\\u001f/\u007f\u00e9\u2028\"");
	}

	@Test
	void integersAndNullAreWrittenPlain() {
		Map<String, Object> map = new LinkedHashMap<>();
		map.put("big", 9007199254740991L);
		map.put("neg", -5);
		map.put("zero", 0);
		map.put("none", null);

		assertThat(json(map)).isEqualTo("{\"big\":9007199254740991,\"neg\":-5,\"none\":null,\"zero\":0}");
	}

	@Test
	void aNumberThatIsNotAnIntegerIsRefused() {
		assertThatThrownBy(() -> CanonicalJson.toBytes(Map.of("v", 1.5))).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void anUnpairedSurrogateIsRefused() {
		assertThatThrownBy(() -> CanonicalJson.toBytes("\uD800")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> CanonicalJson.toBytes("\uDC00x")).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void theBytesAreUtf8() {
		assertThat(CanonicalJson.toBytes("\u00e9")).containsExactly('"', 0xC3, 0xA9, '"');
	}
}
