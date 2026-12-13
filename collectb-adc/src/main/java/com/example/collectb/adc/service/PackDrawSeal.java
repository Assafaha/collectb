package com.example.collectb.adc.service;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Seals what a pack holds and how it was drawn with HMAC-SHA256 under a key kept outside the database (PK-23), so that
 * someone who can only write to the database cannot change a held pack unnoticed. No database access of its own.
 *
 * <p>Format 1, big-endian, byte strings prefixed by their length: domain, format, key id, pack, pack definition, brand,
 * order, buyer, algorithm, seed, input, skipped templates in order, items in position order. Changing it needs a new
 * format number and a way to tell which one a stored seal used.
 */
@Component
@EnableConfigurationProperties(PackSealProperties.class)
public class PackDrawSeal {

	private static final Logger log = LoggerFactory.getLogger(PackDrawSeal.class);
	private static final String DEV_KEY_ID = "dev";
	private static final Pattern KEY_ID = Pattern.compile("[a-z0-9]{1,32}");
	private static final int MIN_KEY_BYTES = 32;
	private static final int FORMAT = 1;
	private static final byte[] DOMAIN = "collectb-pack-seal".getBytes(StandardCharsets.US_ASCII);

	public record Item(int position, UUID packSlotId, UUID templateId, long serial) {

		/** Redacted: pack contents are hidden. */
		@Override
		public String toString() {
			return "Item[position=" + position + "]";
		}
	}

	/** Everything the seal covers; {@code input} is the stored text, character for character. */
	public record Contents(UUID packId, UUID packDefinitionId, UUID brandId, UUID orderId, UUID buyerCollectorId,
			String algorithm, byte[] seed, String input, List<UUID> skipped, List<Item> items) {

		/** Redacted: gives away the pack's contents. */
		@Override
		public String toString() {
			return "Contents[packId=" + packId + "]";
		}
	}

	public record Tag(String keyId, byte[] mac) {
	}

	private final Map<String, SecretKeySpec> keys = new HashMap<>();
	private final String activeKeyId;

	public PackDrawSeal(PackSealProperties properties, Environment environment) {
		if (properties.keys() != null) {
			properties.keys().forEach((id, value) -> keys.put(id, key(id, value)));
		}
		String active = properties.activeKeyId();
		if (hasText(properties.devKeyFile())) {
			// real keys next to a key file mean a deployment that still runs the development profile
			if (hasText(active) || !keys.isEmpty()) {
				throw new IllegalStateException("Set either collectb.adc.pack-seal.dev-key-file or the pack seal keys, "
						+ "not both");
			}
			if (environment.acceptsProfiles(Profiles.of("prod", "production"))) {
				throw new IllegalStateException(
						"collectb.adc.pack-seal.dev-key-file must not be set in the production profile");
			}
			keys.put(DEV_KEY_ID, key(DEV_KEY_ID, devKey(Path.of(properties.devKeyFile()))));
			active = DEV_KEY_ID;
			log.warn("Pack draws are sealed with a generated development key from {}; never for real buyers",
					properties.devKeyFile());
		}
		if (!hasText(active) || !keys.containsKey(active)) {
			throw new IllegalStateException("No pack seal key: set collectb.adc.pack-seal.active-key-id and "
					+ "collectb.adc.pack-seal.keys.<id> to a base64 key of at least " + MIN_KEY_BYTES + " bytes");
		}
		this.activeKeyId = active;
	}

	public Tag seal(Contents contents) {
		return new Tag(activeKeyId, mac(activeKeyId, contents));
	}

	/** @throws PackIntegrityException the seal was made with a key that is not configured */
	public boolean matches(Contents contents, Tag tag) {
		if (!keys.containsKey(tag.keyId())) {
			throw new PackIntegrityException(contents.packId(), PackIntegrityException.Reason.UNKNOWN_KEY);
		}
		return MessageDigest.isEqual(mac(tag.keyId(), contents), tag.mac());
	}

	private byte[] mac(String keyId, Contents contents) {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream out = new DataOutputStream(bytes)) {
			write(out, DOMAIN);
			out.writeByte(FORMAT);
			write(out, keyId.getBytes(StandardCharsets.US_ASCII));
			write(out, contents.packId());
			write(out, contents.packDefinitionId());
			write(out, contents.brandId());
			write(out, contents.orderId());
			write(out, contents.buyerCollectorId());
			write(out, contents.algorithm().getBytes(StandardCharsets.UTF_8));
			write(out, contents.seed());
			write(out, contents.input().getBytes(StandardCharsets.UTF_8));
			out.writeInt(contents.skipped().size());
			for (UUID skipped : contents.skipped()) {
				write(out, skipped);
			}
			out.writeInt(contents.items().size());
			for (Item item : contents.items()) {
				out.writeInt(item.position());
				write(out, item.packSlotId());
				write(out, item.templateId());
				out.writeLong(item.serial());
			}
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(keys.get(keyId));
			return mac.doFinal(bytes.toByteArray());
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("HmacSHA256 is not available", ex);
		}
	}

	private static void write(DataOutputStream out, byte[] value) throws IOException {
		out.writeInt(value.length);
		out.write(value);
	}

	private static void write(DataOutputStream out, UUID value) throws IOException {
		out.writeLong(value.getMostSignificantBits());
		out.writeLong(value.getLeastSignificantBits());
	}

	private static boolean hasText(String value) {
		return value != null && !value.isBlank();
	}

	private static SecretKeySpec key(String id, String base64) {
		if (!KEY_ID.matcher(id).matches()) {
			throw new IllegalStateException("A pack seal key id must be 1 to 32 of a-z and 0-9");
		}
		byte[] bytes;
		try {
			bytes = Base64.getDecoder().decode(base64.strip());
		}
		catch (IllegalArgumentException ex) {
			// the cause would quote the key
			throw new IllegalStateException("Pack seal key '" + id + "' is not base64");
		}
		if (bytes.length < MIN_KEY_BYTES) {
			throw new IllegalStateException("Pack seal key '" + id + "' is shorter than " + MIN_KEY_BYTES + " bytes");
		}
		return new SecretKeySpec(bytes, "HmacSHA256");
	}

	/** Reads the development key, creating it first if there is none. Two processes starting together share one. */
	private static String devKey(Path file) {
		try {
			Path target = file.toAbsolutePath();
			if (Files.notExists(target)) {
				Files.createDirectories(target.getParent());
				byte[] bytes = new byte[MIN_KEY_BYTES];
				new SecureRandom().nextBytes(bytes);
				Path temp = Files.createTempFile(target.getParent(), "pack-seal", ".tmp");
				try {
					Files.writeString(temp, Base64.getEncoder().encodeToString(bytes));
					// a hard link never replaces an existing file, and the file is complete when it appears
					Files.createLink(target, temp);
				}
				catch (FileAlreadyExistsException ex) {
					// another process made it first; use theirs
				}
				finally {
					Files.deleteIfExists(temp);
				}
			}
			return Files.readString(target);
		}
		catch (IOException ex) {
			throw new UncheckedIOException("Cannot read or create the development pack seal key", ex);
		}
	}
}
