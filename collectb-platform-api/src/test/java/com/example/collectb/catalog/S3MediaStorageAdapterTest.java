package com.example.collectb.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.example.collectb.catalog.service.InvalidMediaObjectKeyException;
import com.example.collectb.catalog.service.MediaChecksumAlgorithm;
import com.example.collectb.catalog.service.MediaObjectNotFoundException;
import com.example.collectb.catalog.service.MediaDownloadUrl;
import com.example.collectb.catalog.service.MediaStorageException;
import com.example.collectb.catalog.service.MediaUploadTicket;
import com.example.collectb.catalog.service.StoredObject;

import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.http.SdkHttpFullRequest;
import software.amazon.awssdk.http.SdkHttpMethod;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ChecksumMode;
import software.amazon.awssdk.services.s3.model.ChecksumType;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

/** Adapter behaviour against a mocked S3 client and presigner: no network and no credentials involved. */
class S3MediaStorageAdapterTest {

	private static final byte[] CONTENT = "charizard holographic artwork".getBytes(StandardCharsets.UTF_8);

	private S3Client s3;
	private S3Presigner presigner;
	private S3MediaStorageAdapter adapter;
	private final UUID brand = UUID.randomUUID();
	private final UUID otherBrand = UUID.randomUUID();

	@BeforeEach
	void createAdapter() {
		s3 = mock(S3Client.class);
		presigner = mock(S3Presigner.class);
		adapter = new S3MediaStorageAdapter(s3, presigner, new S3MediaStorageProperties("media-bucket", "eu-west-1",
				"media", "CDN.example.com", Duration.ofMinutes(10), 1024L, null));
	}

	@Test
	void storeWritesTheObjectOnceWithItsChecksumUnderTheBrandKey() throws Exception {
		StoredObject stored = adapter.store(brand, "card.png", "image/png", new ByteArrayInputStream(CONTENT), 1024);

		ArgumentCaptor<PutObjectRequest> request = ArgumentCaptor.forClass(PutObjectRequest.class);
		verify(s3).putObject(request.capture(), any(RequestBody.class));
		assertThat(request.getValue().bucket()).isEqualTo("media-bucket");
		assertThat(request.getValue().key()).isEqualTo("media/" + stored.objectKey());
		assertThat(request.getValue().ifNoneMatch()).isEqualTo("*");
		assertThat(request.getValue().contentType()).isEqualTo("image/png");
		assertThat(request.getValue().checksumSHA256()).isEqualTo(base64Sha256(CONTENT));
		assertThat(stored.objectKey()).startsWith("brands/" + brand + "/media/").endsWith("/card.png");
		assertThat(stored.sizeBytes()).isEqualTo(CONTENT.length);
		assertThat(stored.sha256()).isEqualTo(hexSha256(CONTENT));
		assertThat(stored.storageUri()).isEqualTo(URI.create("s3://media-bucket/media/" + stored.objectKey()));
	}

	@Test
	void storeRejectsOversizedEmptyAndInvalidInputBeforeCallingS3() {
		assertThatThrownBy(() -> adapter.store(brand, "big.bin", null, new ByteArrayInputStream(new byte[2048]), 4096))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("maximum size");
		assertThatThrownBy(() -> adapter.store(brand, "big.bin", null, new ByteArrayInputStream(CONTENT), 5))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("maximum size");
		assertThatThrownBy(() -> adapter.store(brand, "empty.bin", null, new ByteArrayInputStream(new byte[0]), 1024))
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("empty");
		assertThatThrownBy(() -> adapter.store(brand, "../x.png", null, new ByteArrayInputStream(CONTENT), 1024))
				.isInstanceOf(InvalidMediaObjectKeyException.class);
		verify(s3, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
	}

	@Test
	void statReportsSizeAndMapsMissingObjectsToEmpty() {
		String key = key(brand, "card.png");
		when(s3.headObject(any(HeadObjectRequest.class)))
				.thenReturn(HeadObjectResponse.builder().contentLength(42L).contentType("image/png").build());

		assertThat(adapter.stat(brand, key)).get().satisfies(found -> {
			assertThat(found.sizeBytes()).isEqualTo(42);
			assertThat(found.contentType()).isEqualTo("image/png");
			assertThat(found.sha256()).isNull();
		});
		assertThat(adapter.exists(brand, key)).isTrue();

		when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(NoSuchKeyException.builder().statusCode(404).build());
		assertThat(adapter.stat(brand, key)).isEmpty();
		assertThat(adapter.exists(brand, key)).isFalse();

		when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(S3Exception.builder().statusCode(500).build());
		assertThatThrownBy(() -> adapter.stat(brand, key)).isInstanceOf(MediaStorageException.class);
	}

	@Test
	void sha256UsesTheChecksumS3VerifiedAtUploadWithoutDownloading() throws Exception {
		String key = key(brand, "card.png");
		when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(HeadObjectResponse.builder()
				.checksumSHA256(base64Sha256(CONTENT)).checksumType(ChecksumType.FULL_OBJECT).build());

		assertThat(adapter.checksum(brand, key)).isEqualTo(hexSha256(CONTENT));

		ArgumentCaptor<HeadObjectRequest> head = ArgumentCaptor.forClass(HeadObjectRequest.class);
		verify(s3).headObject(head.capture());
		assertThat(head.getValue().checksumMode()).isEqualTo(ChecksumMode.ENABLED);
		assertThat(head.getValue().key()).isEqualTo("media/" + key);
		verify(s3, never()).getObject(any(GetObjectRequest.class));
	}

	@Test
	void checksumStreamsTheObjectWhenS3HasNoUsableChecksumOrForSha512() throws Exception {
		String key = key(brand, "card.png");
		when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(HeadObjectResponse.builder().build());
		when(s3.getObject(any(GetObjectRequest.class))).thenAnswer(call -> object(CONTENT));

		assertThat(adapter.checksum(brand, key)).isEqualTo(hexSha256(CONTENT));
		assertThat(adapter.checksum(brand, key, MediaChecksumAlgorithm.SHA_512))
				.isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(CONTENT)));

		// a composite (multipart) checksum is not the digest of the whole object, so the object is streamed
		when(s3.headObject(any(HeadObjectRequest.class))).thenReturn(HeadObjectResponse.builder()
				.checksumSHA256("composite-value").checksumType(ChecksumType.COMPOSITE).build());
		assertThat(adapter.checksum(brand, key)).isEqualTo(hexSha256(CONTENT));
	}

	@Test
	void checksumOfAMissingObjectIsNotFound() {
		String key = key(brand, "card.png");
		when(s3.headObject(any(HeadObjectRequest.class))).thenThrow(NoSuchKeyException.builder().statusCode(404).build());
		when(s3.getObject(any(GetObjectRequest.class))).thenThrow(NoSuchKeyException.builder().statusCode(404).build());

		assertThatThrownBy(() -> adapter.checksum(brand, key)).isInstanceOf(MediaObjectNotFoundException.class);
		assertThatThrownBy(() -> adapter.checksum(brand, key, MediaChecksumAlgorithm.SHA_512))
				.isInstanceOf(MediaObjectNotFoundException.class);
	}

	@Test
	void anotherBrandsKeyIsRejectedBeforeCallingS3() {
		String key = key(otherBrand, "card.png");

		assertThatThrownBy(() -> adapter.stat(brand, key)).isInstanceOf(InvalidMediaObjectKeyException.class);
		assertThatThrownBy(() -> adapter.checksum(brand, key)).isInstanceOf(InvalidMediaObjectKeyException.class);
		assertThatThrownBy(() -> adapter.readUri(brand, key)).isInstanceOf(InvalidMediaObjectKeyException.class);
		verify(s3, never()).headObject(any(HeadObjectRequest.class));
	}

	@Test
	void resolveKeyAcceptsOnlyTheConfiguredBucketAndCloudFrontHost() {
		String key = key(brand, "card.png");

		assertThat(adapter.resolveKey(brand, URI.create("s3://media-bucket/media/" + key))).contains(key);
		assertThat(adapter.resolveKey(brand, URI.create("S3://Media-Bucket/media/" + key))).contains(key);
		assertThat(adapter.resolveKey(brand, URI.create("https://cdn.example.com/" + key))).contains(key);
		for (String other : new String[] {"s3://other-bucket/media/" + key, "s3://media-bucket/" + key,
				"s3://media-bucket/other/" + key, "https://evil.example.com/" + key,
				"https://cdn.example.com.evil.com/" + key, "http://cdn.example.com/" + key,
				"https://user@cdn.example.com/" + key, "https://cdn.example.com:8443/" + key,
				"https://cdn.example.com/" + key + "?x=1", "https://cdn.example.com/" + key + "#f",
				"file:///etc/passwd", "local:/" + key, "s3:media-bucket/media/" + key}) {
			assertThat(adapter.resolveKey(brand, URI.create(other))).as(other).isEmpty();
		}
		assertThat(adapter.resolveKey(brand, null)).isEmpty();
	}

	@Test
	void resolveKeyRejectsAnotherBrandsAndMalformedKeys() {
		String foreign = key(otherBrand, "card.png");

		assertThatThrownBy(() -> adapter.resolveKey(brand, URI.create("s3://media-bucket/media/" + foreign)))
				.isInstanceOf(InvalidMediaObjectKeyException.class);
		assertThatThrownBy(() -> adapter.resolveKey(brand, URI.create("https://cdn.example.com/" + foreign)))
				.isInstanceOf(InvalidMediaObjectKeyException.class);
		assertThatThrownBy(() -> adapter.resolveKey(brand, URI.create("s3://media-bucket/media/../x")))
				.isInstanceOf(InvalidMediaObjectKeyException.class);
		assertThatThrownBy(() -> adapter.resolveKey(brand, URI.create("https://cdn.example.com/%2e%2e/x")))
				.isInstanceOf(InvalidMediaObjectKeyException.class);
	}

	@Test
	void readUriIsTheCanonicalS3Uri() {
		String key = key(brand, "card.png");

		assertThat(adapter.readUri(brand, key)).isEqualTo(URI.create("s3://media-bucket/media/" + key));
	}

	@Test
	void createDownloadUsesTheDeliveryUrlWhenCloudFrontIsConfigured() {
		String key = key(brand, "card.png");

		MediaDownloadUrl download = adapter.createDownload(brand, key);

		assertThat(download.url()).isEqualTo(URI.create("https://cdn.example.com/" + key));
		assertThat(download.expiresAt()).isAfter(Instant.now());
		verify(presigner, never()).presignGetObject(any(GetObjectPresignRequest.class));
	}

	@Test
	void createDownloadPresignsAShortLivedGetForTheBrandKeyWithoutCloudFront() {
		S3MediaStorageAdapter direct = new S3MediaStorageAdapter(s3, presigner, new S3MediaStorageProperties(
				"media-bucket", "eu-west-1", "media", null, Duration.ofMinutes(10), 1024L, null));
		when(presigner.presignGetObject(any(GetObjectPresignRequest.class))).thenReturn(PresignedGetObjectRequest
				.builder().expiration(Instant.parse("2026-12-03T12:10:00Z")).isBrowserExecutable(true)
				.signedHeaders(Map.of("host", List.of("media-bucket.s3.eu-west-1.amazonaws.com")))
				.httpRequest(SdkHttpFullRequest.builder().method(SdkHttpMethod.GET)
						.uri(URI.create("https://media-bucket.s3.eu-west-1.amazonaws.com/signed?X-Amz-Signature=secret"))
						.build())
				.build());
		String key = key(brand, "card.png");

		MediaDownloadUrl download = direct.createDownload(brand, key);

		ArgumentCaptor<GetObjectPresignRequest> request = ArgumentCaptor.forClass(GetObjectPresignRequest.class);
		verify(presigner).presignGetObject(request.capture());
		assertThat(request.getValue().signatureDuration()).isEqualTo(Duration.ofMinutes(10));
		assertThat(request.getValue().getObjectRequest().bucket()).isEqualTo("media-bucket");
		assertThat(request.getValue().getObjectRequest().key()).isEqualTo("media/" + key);
		assertThat(download.expiresAt()).isEqualTo(Instant.parse("2026-12-03T12:10:00Z"));
		// the presigned URL is a bearer credential and must not appear when the value is printed or logged
		assertThat(download.toString()).doesNotContain("Signature").doesNotContain("amazonaws");
	}

	@Test
	void createDownloadRejectsAnotherBrandsKeyAndMapsProviderFailures() {
		assertThatThrownBy(() -> adapter.createDownload(brand, key(otherBrand, "card.png")))
				.isInstanceOf(RuntimeException.class);
		S3MediaStorageAdapter direct = new S3MediaStorageAdapter(s3, presigner, new S3MediaStorageProperties(
				"media-bucket", "eu-west-1", "media", null, Duration.ofMinutes(10), 1024L, null));
		when(presigner.presignGetObject(any(GetObjectPresignRequest.class)))
				.thenThrow(software.amazon.awssdk.core.exception.SdkClientException.create("no credentials"));

		assertThatThrownBy(() -> direct.createDownload(brand, key(brand, "card.png")))
				.isInstanceOf(MediaStorageException.class);
	}

	@Test
	void createUploadSignsLengthTypeAndChecksumAndNeverOverwrites() throws Exception {
		when(presigner.presignPutObject(any(PutObjectPresignRequest.class))).thenReturn(PresignedPutObjectRequest
				.builder().expiration(Instant.parse("2026-12-02T12:10:00Z")).isBrowserExecutable(true)
				.signedHeaders(Map.of("host", List.of("media-bucket.s3.eu-west-1.amazonaws.com"), "content-length",
						List.of("29"), "content-type", List.of("image/png")))
				.httpRequest(SdkHttpFullRequest.builder().method(SdkHttpMethod.PUT)
						.uri(URI.create("https://media-bucket.s3.eu-west-1.amazonaws.com/signed?X-Amz-Signature=secret"))
						.build())
				.build());

		MediaUploadTicket ticket = adapter.createUpload(brand, "card.png", "image/png", 29, hexSha256(CONTENT));

		ArgumentCaptor<PutObjectPresignRequest> request = ArgumentCaptor.forClass(PutObjectPresignRequest.class);
		verify(presigner).presignPutObject(request.capture());
		assertThat(request.getValue().signatureDuration()).isEqualTo(Duration.ofMinutes(10));
		PutObjectRequest put = request.getValue().putObjectRequest();
		assertThat(put.bucket()).isEqualTo("media-bucket");
		assertThat(put.key()).isEqualTo("media/" + ticket.objectKey());
		assertThat(put.contentLength()).isEqualTo(29);
		assertThat(put.contentType()).isEqualTo("image/png");
		assertThat(put.checksumSHA256()).isEqualTo(base64Sha256(CONTENT));
		assertThat(put.ifNoneMatch()).isEqualTo("*");

		assertThat(ticket.objectKey()).startsWith("brands/" + brand + "/media/").endsWith("/card.png");
		assertThat(ticket.method()).isEqualTo("PUT");
		assertThat(ticket.storageUri()).isEqualTo(URI.create("s3://media-bucket/media/" + ticket.objectKey()));
		assertThat(ticket.deliveryUri()).isEqualTo(URI.create("https://cdn.example.com/" + ticket.objectKey()));
		assertThat(ticket.expiresAt()).isEqualTo(Instant.parse("2026-12-02T12:10:00Z"));
		assertThat(ticket.requiredHeaders()).containsEntry("content-type", "image/png")
				.containsEntry("x-amz-checksum-sha256", base64Sha256(CONTENT)).containsEntry("if-none-match", "*")
				.doesNotContainKeys("host", "content-length");
		// the presigned URL is a bearer credential and must not appear when the ticket is printed or logged
		assertThat(ticket.toString()).doesNotContain("X-Amz-Signature").doesNotContain("secret");
	}

	/** Signs offline with the real SDK presigner (placeholder credentials, no network) to see what really gets signed. */
	@Test
	void theRealPresignerSignsLengthTypeChecksumAndIfNoneMatch() {
		try (S3Presigner real = S3Presigner.builder().region(software.amazon.awssdk.regions.Region.EU_WEST_1)
				.credentialsProvider(software.amazon.awssdk.auth.credentials.StaticCredentialsProvider.create(
						software.amazon.awssdk.auth.credentials.AwsBasicCredentials.create("test-key-id",
								"test-not-a-real-secret")))
				.build()) {
			S3MediaStorageAdapter signing = new S3MediaStorageAdapter(s3, real, new S3MediaStorageProperties(
					"media-bucket", "eu-west-1", "media", "cdn.example.com", Duration.ofMinutes(10), 1024L, null));

			MediaUploadTicket ticket = signing.createUpload(brand, "card.png", "image/png", 29, hexSha256(CONTENT));

			String url = ticket.uploadUrl().toString();
			String signed = java.net.URLDecoder.decode(
					java.util.Arrays.stream(url.substring(url.indexOf('?') + 1).split("&"))
							.filter(p -> p.startsWith("X-Amz-SignedHeaders=")).findFirst().orElse(""),
					StandardCharsets.UTF_8).toLowerCase();
			assertThat(signed).contains("content-length", "content-type", "x-amz-checksum-sha256", "host");
			assertThat(url).contains("X-Amz-Expires=600");
			// if-none-match may be signed as a header or carried as a signed query parameter, never silently dropped
			assertThat(signed.contains("if-none-match") || url.toLowerCase().contains("if-none-match"))
					.as("If-None-Match must be covered by the signature").isTrue();
		}
	}

	@Test
	void createUploadRejectsInvalidRequestsWithoutPresigning() {
		String sha = hexSha256(CONTENT);

		assertThatThrownBy(() -> adapter.createUpload(brand, "card.png", "image/png", 1025, sha))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> adapter.createUpload(brand, "card.png", "image/png", 0, sha))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> adapter.createUpload(brand, "card.png", " ", 10, sha))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> adapter.createUpload(brand, "card.png", "image/png", 10, "ABC"))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> adapter.createUpload(brand, "../card.png", "image/png", 10, sha))
				.isInstanceOf(InvalidMediaObjectKeyException.class);
		verify(presigner, never()).presignPutObject(any(PutObjectPresignRequest.class));
	}

	@Test
	void theConfiguredUploadLimitIsExposed() {
		assertThat(adapter.maxUploadBytes()).isEqualTo(1024);
	}

	private String key(UUID brandId, String name) {
		return "brands/" + brandId + "/media/" + UUID.randomUUID() + "/" + name;
	}

	private static ResponseInputStream<GetObjectResponse> object(byte[] bytes) {
		return new ResponseInputStream<>(GetObjectResponse.builder().build(),
				AbortableInputStream.create(new ByteArrayInputStream(bytes)));
	}

	private static String hexSha256(byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static String base64Sha256(byte[] bytes) {
		return Base64.getEncoder().encodeToString(HexFormat.of().parseHex(hexSha256(bytes)));
	}
}
