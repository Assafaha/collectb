package com.example.collectb.catalog;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.example.collectb.catalog.service.MediaStoragePort;

import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * Development convenience: uploads the artwork of the seeded sample template (007-seed-catalog-demo.xml) to the
 * configured S3-compatible bucket at the key its media_asset row already points to, because Liquibase can only write
 * database rows. It does nothing outside the development profile, without S3 storage, when the seed row is absent, when
 * the row does not refer to the configured bucket, or when the object already exists. A failure is logged, never fatal.
 */
@Component
@Profile("development")
@ConditionalOnProperty(name = "collectb.media.storage.type", havingValue = "s3")
class DevSeedMediaUploader implements ApplicationRunner {

	static final UUID BRAND_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
	static final UUID MEDIA_ASSET_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
	static final String IMAGE_RESOURCE = "dev-seed/cel25c-004.png";

	private static final Logger log = LoggerFactory.getLogger(DevSeedMediaUploader.class);

	private final JdbcTemplate jdbc;
	private final MediaStoragePort storage;
	private final S3Client s3;
	private final S3MediaStorageProperties properties;

	DevSeedMediaUploader(JdbcTemplate jdbc, MediaStoragePort storage, S3Client s3, S3MediaStorageProperties properties) {
		this.jdbc = jdbc;
		this.storage = storage;
		this.s3 = s3;
		this.properties = properties;
	}

	@Override
	public void run(ApplicationArguments args) {
		try {
			upload();
		} catch (RuntimeException | IOException ex) {
			log.warn("Could not upload the development seed image to media storage: {}", ex.toString());
		}
	}

	private void upload() throws IOException {
		List<String> uris = jdbc.queryForList("select storage_uri from media_asset where media_asset_id = ?", String.class,
				MEDIA_ASSET_ID);
		if (uris.isEmpty()) {
			return;
		}
		String key = storage.resolveKey(BRAND_ID, URI.create(uris.get(0))).orElse(null);
		if (key == null) {
			log.info("The development seed image is not in the configured bucket ({}); not uploading it", uris.get(0));
			return;
		}
		if (storage.stat(BRAND_ID, key).isPresent()) {
			return;
		}
		byte[] image = new ClassPathResource(IMAGE_RESOURCE).getContentAsByteArray();
		s3.putObject(PutObjectRequest.builder().bucket(properties.bucket()).key(properties.prefix() + key)
				.contentType("image/png").ifNoneMatch("*").build(), RequestBody.fromBytes(image));
		log.info("Uploaded the development seed image to {}", uris.get(0));
	}
}
