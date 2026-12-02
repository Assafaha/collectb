package com.example.collectb.catalog;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import com.example.collectb.catalog.service.MediaStoragePort;

/**
 * Settings of the S3 media storage adapter ({@code collectb.media.storage.type=s3}). There is deliberately no
 * credentials property: AWS credentials come only from the default provider chain (environment variables, an
 * IAM role or workload identity), so a secret can never be committed in configuration.
 *
 * @param bucket           S3 bucket (required)
 * @param region           AWS region (required)
 * @param keyPrefix        optional prefix inside the bucket, for example {@code media/}; also the CloudFront origin path
 * @param cloudfrontDomain CloudFront domain serving the bucket, for example {@code d111.cloudfront.net}
 *                         (required in the prod/production profile)
 * @param presignTtl       lifetime of an upload ticket (default 10 minutes, at most 1 hour)
 * @param maxUploadBytes   largest accepted upload (default {@link MediaStoragePort#DEFAULT_MAX_UPLOAD_BYTES})
 * @param endpointOverride S3-compatible endpoint (MinIO, LocalStack); allowed only in the development profile
 */
@ConfigurationProperties("collectb.media.storage.s3")
public record S3MediaStorageProperties(String bucket, String region, @DefaultValue("") String keyPrefix,
		String cloudfrontDomain, @DefaultValue("PT10M") Duration presignTtl, Long maxUploadBytes,
		URI endpointOverride) {

	private static final Pattern PREFIX = Pattern.compile("([A-Za-z0-9_-]+/)*");
	private static final Pattern DOMAIN = Pattern.compile("[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?");

	/** Fails startup with a clear message if the settings are incomplete or unsafe for the active profiles. */
	public void validate(Environment environment) {
		if (isBlank(bucket)) {
			throw new IllegalStateException("collectb.media.storage.s3.bucket is required when "
					+ "collectb.media.storage.type=s3");
		}
		if (isBlank(region)) {
			throw new IllegalStateException("collectb.media.storage.s3.region is required when "
					+ "collectb.media.storage.type=s3");
		}
		if (!PREFIX.matcher(prefix()).matches()) {
			throw new IllegalStateException(
					"collectb.media.storage.s3.key-prefix must look like 'media/' or 'a/b/' (letters, digits, '_' '-')");
		}
		if (presignTtl == null || presignTtl.isNegative() || presignTtl.isZero()
				|| presignTtl.compareTo(Duration.ofHours(1)) > 0) {
			throw new IllegalStateException("collectb.media.storage.s3.presign-ttl must be between 1 second and 1 hour");
		}
		if (maxUploadBytes != null && maxUploadBytes <= 0) {
			throw new IllegalStateException("collectb.media.storage.s3.max-upload-bytes must be positive");
		}
		if (!isBlank(cloudfrontDomain) && !DOMAIN.matcher(cloudfrontDomain.trim()).matches()) {
			throw new IllegalStateException(
					"collectb.media.storage.s3.cloudfront-domain must be a bare host name without scheme or path");
		}
		boolean production = environment.acceptsProfiles(Profiles.of("prod", "production"));
		if (endpointOverride != null && (!environment.acceptsProfiles(Profiles.of("development")) || production)) {
			throw new IllegalStateException(
					"collectb.media.storage.s3.endpoint-override is allowed only in the development profile");
		}
		if (production && isBlank(cloudfrontDomain)) {
			throw new IllegalStateException(
					"collectb.media.storage.s3.cloudfront-domain is required in the production profile");
		}
	}

	/** The key prefix with a trailing slash, or empty. */
	public String prefix() {
		if (isBlank(keyPrefix)) {
			return "";
		}
		String trimmed = keyPrefix.trim();
		return trimmed.endsWith("/") ? trimmed : trimmed + "/";
	}

	public String cloudfrontHost() {
		return isBlank(cloudfrontDomain) ? null : cloudfrontDomain.trim().toLowerCase(Locale.ROOT);
	}

	public long effectiveMaxUploadBytes() {
		return maxUploadBytes == null ? MediaStoragePort.DEFAULT_MAX_UPLOAD_BYTES : maxUploadBytes;
	}

	private static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}
}
