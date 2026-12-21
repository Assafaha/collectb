package com.example.collectb.adc.service;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * JSON in the canonical form of RFC 8785 (JCS), for the values the platform hashes: objects with keys in UTF-16 code
 * unit order, arrays in their given order, strings, integers, booleans and null. No whitespace. A number that is not an
 * integer is refused, which sidesteps the number formatting rules of the RFC; a string with an unpaired surrogate is
 * refused because it is not valid Unicode.
 */
public final class CanonicalJson {

	private CanonicalJson() {
	}

	/** The canonical UTF-8 bytes of the value (a {@link Map}, {@link Collection}, string, integer, boolean or null). */
	public static byte[] toBytes(Object value) {
		StringBuilder out = new StringBuilder();
		write(out, value);
		return out.toString().getBytes(StandardCharsets.UTF_8);
	}

	private static void write(StringBuilder out, Object value) {
		if (value == null) {
			out.append("null");
		}
		else if (value instanceof Boolean flag) {
			out.append(flag ? "true" : "false");
		}
		else if (value instanceof Long || value instanceof Integer || value instanceof Short || value instanceof Byte
				|| value instanceof BigInteger) {
			out.append(value);
		}
		else if (value instanceof CharSequence text) {
			writeString(out, text);
		}
		else if (value instanceof Map<?, ?> map) {
			List<String> keys = new ArrayList<>();
			for (Object key : map.keySet()) {
				if (!(key instanceof String name)) {
					throw new IllegalArgumentException("A JSON object key must be a string");
				}
				keys.add(name);
			}
			keys.sort(null); // String order is UTF-16 code unit order, as RFC 8785 requires
			out.append('{');
			boolean first = true;
			for (String key : keys) {
				if (!first) {
					out.append(',');
				}
				first = false;
				writeString(out, key);
				out.append(':');
				write(out, map.get(key));
			}
			out.append('}');
		}
		else if (value instanceof Collection<?> items) {
			out.append('[');
			boolean first = true;
			for (Object item : items) {
				if (!first) {
					out.append(',');
				}
				first = false;
				write(out, item);
			}
			out.append(']');
		}
		else {
			throw new IllegalArgumentException("Not a canonical JSON value: " + value.getClass().getSimpleName());
		}
	}

	private static void writeString(StringBuilder out, CharSequence text) {
		out.append('"');
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			switch (c) {
				case '"' -> out.append("\\\"");
				case '\\' -> out.append("\\\\");
				case '\b' -> out.append("\\b");
				case '\f' -> out.append("\\f");
				case '\n' -> out.append("\\n");
				case '\r' -> out.append("\\r");
				case '\t' -> out.append("\\t");
				default -> {
					if (c < 0x20) {
						out.append(String.format("\\u%04x", (int) c));
					}
					else if (Character.isHighSurrogate(c)) {
						if (i + 1 >= text.length() || !Character.isLowSurrogate(text.charAt(i + 1))) {
							throw new IllegalArgumentException("Not valid Unicode: unpaired surrogate");
						}
						out.append(c).append(text.charAt(++i));
					}
					else if (Character.isLowSurrogate(c)) {
						throw new IllegalArgumentException("Not valid Unicode: unpaired surrogate");
					}
					else {
						out.append(c);
					}
				}
			}
		}
		out.append('"');
	}
}
