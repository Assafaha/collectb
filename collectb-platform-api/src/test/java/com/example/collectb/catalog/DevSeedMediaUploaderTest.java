package com.example.collectb.catalog;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.collectb.catalog.service.MediaStoragePort;
import com.example.collectb.catalog.service.StoredObject;

import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

class DevSeedMediaUploaderTest {

	private static final String KEY = "brands/" + DevSeedMediaUploader.BRAND_ID + "/media/"
			+ DevSeedMediaUploader.MEDIA_ASSET_ID + "/cel25c-004.png";
	private static final String URI_IN_BUCKET = "s3://dev-bucket/media/" + KEY;

	private JdbcTemplate jdbc;
	private MediaStoragePort storage;
	private S3Client s3;
	private DevSeedMediaUploader uploader;

	@BeforeEach
	void setUp() {
		jdbc = mock(JdbcTemplate.class);
		storage = mock(MediaStoragePort.class);
		s3 = mock(S3Client.class);
		uploader = new DevSeedMediaUploader(jdbc, storage, s3, new S3MediaStorageProperties("dev-bucket", "eu-west-1",
				"media", null, Duration.ofMinutes(10), null, URI.create("http://localhost:9000")));
	}

	private void seedRowPointsAt(String uri) {
		when(jdbc.queryForList(any(String.class), eq(String.class), eq(DevSeedMediaUploader.BRAND_ID)))
				.thenReturn(List.of(uri));
	}

	@Test
	void uploadsTheBundledImageOnceAtTheKeyOfTheSeedRow() {
		seedRowPointsAt(URI_IN_BUCKET);
		when(storage.resolveKey(DevSeedMediaUploader.BRAND_ID, URI.create(URI_IN_BUCKET))).thenReturn(Optional.of(KEY));
		when(storage.stat(DevSeedMediaUploader.BRAND_ID, KEY)).thenReturn(Optional.empty());

		uploader.run(null);

		ArgumentCaptor<PutObjectRequest> request = ArgumentCaptor.forClass(PutObjectRequest.class);
		verify(s3).putObject(request.capture(), any(RequestBody.class));
		assertThat(request.getValue().bucket()).isEqualTo("dev-bucket");
		assertThat(request.getValue().key()).isEqualTo("media/" + KEY);
		assertThat(request.getValue().contentType()).isEqualTo("image/png");
		assertThat(request.getValue().ifNoneMatch()).isEqualTo("*");
	}

	@Test
	void doesNothingWhenTheObjectAlreadyExistsTheRowIsMissingOrTheBucketDiffers() {
		seedRowPointsAt(URI_IN_BUCKET);
		when(storage.resolveKey(any(), any())).thenReturn(Optional.of(KEY));
		when(storage.stat(DevSeedMediaUploader.BRAND_ID, KEY))
				.thenReturn(Optional.of(new StoredObject(KEY, URI.create(URI_IN_BUCKET), 1, null, "image/png")));
		uploader.run(null);

		when(jdbc.queryForList(any(String.class), eq(String.class), eq(DevSeedMediaUploader.BRAND_ID)))
				.thenReturn(List.of());
		uploader.run(null);

		seedRowPointsAt("s3://dev-bucket/media/brands/x/media/y/uploaded-by-hand.png"); // no bundled file of that name
		uploader.run(null);

		seedRowPointsAt("s3://another-bucket/" + KEY);
		when(storage.resolveKey(any(), any())).thenReturn(Optional.empty());
		uploader.run(null);

		verify(s3, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
	}

	@Test
	void uploadsEveryBundledImageAndASingleFailureDoesNotSkipTheOthers() {
		String venusaur = "s3://dev-bucket/media/brands/b/media/m1/venusaur-base1-015.png";
		String pikachu = "s3://dev-bucket/media/brands/b/media/m2/pikachu-base1-058.png";
		when(jdbc.queryForList(any(String.class), eq(String.class), eq(DevSeedMediaUploader.BRAND_ID)))
				.thenReturn(List.of(venusaur, pikachu));
		when(storage.resolveKey(any(), eq(URI.create(venusaur)))).thenReturn(Optional.of("k1"));
		when(storage.resolveKey(any(), eq(URI.create(pikachu)))).thenReturn(Optional.of("k2"));
		when(storage.stat(any(), any())).thenReturn(Optional.empty());
		when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
				.thenThrow(SdkClientException.create("connection refused"))
				.thenReturn(null);

		uploader.run(null);

		verify(s3, org.mockito.Mockito.times(2)).putObject(any(PutObjectRequest.class), any(RequestBody.class));
	}

	@Test
	void aStorageFailureIsLoggedAndNeverStopsStartup() {
		seedRowPointsAt(URI_IN_BUCKET);
		when(storage.resolveKey(any(), any())).thenReturn(Optional.of(KEY));
		when(storage.stat(any(), any())).thenReturn(Optional.empty());
		when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
				.thenThrow(SdkClientException.create("connection refused"));

		assertThatCode(() -> uploader.run(null)).doesNotThrowAnyException();
	}
}
