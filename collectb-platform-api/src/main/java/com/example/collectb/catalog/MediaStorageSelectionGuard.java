package com.example.collectb.catalog;

import java.util.Set;

import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Startup check of {@code collectb.media.storage.type}: only {@code local}, {@code s3} or {@code none} (the default)
 * are valid, so a typo cannot silently leave media storage unconfigured, and the production profile must use
 * {@code s3} (never the development adapter, never no adapter).
 */
@Component
class MediaStorageSelectionGuard {

	private static final Set<String> TYPES = Set.of("local", "s3", "none");

	MediaStorageSelectionGuard(Environment environment) {
		String type = environment.getProperty("collectb.media.storage.type", "none");
		if (!TYPES.contains(type)) {
			throw new IllegalStateException("collectb.media.storage.type must be one of " + TYPES + " but was '"
					+ type + "'");
		}
		if (environment.acceptsProfiles(Profiles.of("prod", "production")) && !type.equals("s3")) {
			throw new IllegalStateException(
					"The production profile requires collectb.media.storage.type=s3 (found '" + type + "')");
		}
	}
}
