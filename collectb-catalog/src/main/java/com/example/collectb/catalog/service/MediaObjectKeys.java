package com.example.collectb.catalog.service;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Brand-scoped object keys, shared by every {@link MediaStoragePort} adapter. A key always has exactly the form
 * {@code brands/{brandId}/media/{uuid}/{name}}, which excludes traversal and cross-brand access by construction.
 * Files the platform writes for itself (the card metadata files) use {@code .../private/...} instead; those keys are never
 * a media asset and are never delivered through the public media path.
 */
public final class MediaObjectKeys {

	private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,99}");
	/** Device names Windows reserves, with or without an extension (CON, NUL.png, ...). */
	private static final Pattern WINDOWS_RESERVED = Pattern.compile("(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\..*)?");

	private MediaObjectKeys() {
	}

	/** A new unique key for the brand; {@code objectName} is validated and used only as the last segment. */
	public static String forBrand(UUID brandId, String objectName) {
		requireBrand(brandId);
		requireName(objectName);
		return "brands/" + brandId + "/media/" + UUID.randomUUID() + "/" + objectName;
	}

	/** A new unique key in the brand's private area, for files the platform writes itself. */
	public static String forBrandPrivate(UUID brandId, String objectName) {
		requireBrand(brandId);
		requireName(objectName);
		return "brands/" + brandId + "/private/" + UUID.randomUUID() + "/" + objectName;
	}

	/** Like {@link #requireOwnedBy} but for a key in the private area. */
	public static String requireOwnedByPrivate(UUID brandId, String objectKey) {
		return require(brandId, objectKey, "private");
	}

	/** Returns the key unchanged if it is well formed and belongs to the brand, otherwise throws. */
	public static String requireOwnedBy(UUID brandId, String objectKey) {
		return require(brandId, objectKey, "media");
	}

	private static String require(UUID brandId, String objectKey, String area) {
		requireBrand(brandId);
		if (objectKey == null) {
			throw new InvalidMediaObjectKeyException("objectKey is required");
		}
		String[] parts = objectKey.split("/", -1);
		boolean wellFormed = parts.length == 5 && parts[0].equals("brands") && parts[2].equals(area)
				&& isUuid(parts[1]) && isUuid(parts[3]) && isValidName(parts[4]);
		if (!wellFormed) {
			throw new InvalidMediaObjectKeyException("Not a valid media object key");
		}
		if (!parts[1].equals(brandId.toString())) {
			throw new InvalidMediaObjectKeyException("Media object key does not belong to this brand");
		}
		return objectKey;
	}

	private static void requireName(String objectName) {
		if (objectName == null || !isValidName(objectName)) {
			throw new InvalidMediaObjectKeyException("objectName must be 1-100 characters of letters, digits, '.', "
					+ "'_' or '-', start with a letter or digit, not end with '.' and not be a reserved device name");
		}
	}

	private static boolean isValidName(String name) {
		return NAME.matcher(name).matches() && !name.contains("..") && !name.endsWith(".")
				&& !WINDOWS_RESERVED.matcher(name).matches();
	}

	private static void requireBrand(UUID brandId) {
		if (brandId == null) {
			throw new InvalidMediaObjectKeyException("brandId is required");
		}
	}

	private static boolean isUuid(String value) {
		try {
			return UUID.fromString(value).toString().equals(value);
		} catch (IllegalArgumentException ex) {
			return false;
		}
	}
}
