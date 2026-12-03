package com.example.collectb.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import com.example.collectb.catalog.service.MediaChecksumAlgorithm;
import com.example.collectb.catalog.service.MediaObjectNotFoundException;
import com.example.collectb.catalog.service.MediaUploadTicket;
import com.example.collectb.catalog.service.StoredObject;

import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * Exercises {@link S3MediaStorageAdapter} against a real S3-compatible server (LocalStack in a container; MinIO no longer publishes Docker images), built through
 * the production {@link S3MediaStorageConfiguration} with the endpoint override. It checks what mocks cannot: that the
 * presigned PUT is accepted with exactly the returned headers, a wrong body or second PUT is refused, an expired URL is
 * refused, and checksums round-trip. LocalStack is not AWS, so a pass is strong evidence but not proof for real S3.
 *
 * <p>The credentials below are the throw-away test container's defaults and are handed to the SDK through its
 * standard system properties, the same default provider chain production uses.
 */
class S3MediaStorageLocalStackIT {

	private static final String BUCKET = "collectb-test-media";
	private static final String ACCESS_KEY = "test";
	private static final String SECRET_KEY = "test";
	private static final byte[] CONTENT = "charizard holographic artwork".getBytes(StandardCharsets.UTF_8);

	/** Signature validation is switched on so the server really checks the presigned signature and expiry. */
	static final GenericContainer<?> S3_SERVER = new GenericContainer<>("localstack/localstack:3.8")
			.withEnv("SERVICES", "s3").withEnv("S3_SKIP_SIGNATURE_VALIDATION", "0").withExposedPorts(4566)
			.waitingFor(Wait.forLogMessage("(?s).*Ready\\..*", 1).withStartupTimeout(Duration.ofMinutes(3)));

	private static S3Client s3;
	private static S3Presigner presigner;
	private static S3MediaStorageAdapter adapter;
	private static S3MediaStorageAdapter shortLivedAdapter;
	private static URI endpointUri;
	private static final HttpClient HTTP = HttpClient.newHttpClient();
	private final UUID brand = UUID.randomUUID();

	@BeforeAll
	static void connect() {
		// Optional: run the same tests against an already running server, e.g. the MinIO from docker-compose.yml:
		// -Dcollectb.it.s3.endpoint=http://localhost:9000 -Dcollectb.it.s3.access-key=... -Dcollectb.it.s3.secret-key=...
		String external = System.getProperty("collectb.it.s3.endpoint");
		if (external == null) {
			S3_SERVER.start();
		}
		System.setProperty("aws.accessKeyId", System.getProperty("collectb.it.s3.access-key", ACCESS_KEY));
		System.setProperty("aws.secretAccessKey", System.getProperty("collectb.it.s3.secret-key", SECRET_KEY));
		String endpoint = external != null ? external
				: "http://" + S3_SERVER.getHost() + ":" + S3_SERVER.getMappedPort(4566);
		endpointUri = URI.create(endpoint);
		S3MediaStorageProperties properties = new S3MediaStorageProperties(BUCKET, "eu-west-1", "media", "cdn.example.com",
				Duration.ofMinutes(5), null, URI.create(endpoint));
		MockEnvironment environment = new MockEnvironment();
		environment.setActiveProfiles("development");
		S3MediaStorageConfiguration configuration = new S3MediaStorageConfiguration();
		s3 = configuration.s3MediaStorageClient(properties, environment);
		presigner = configuration.s3MediaStoragePresigner(properties, environment);
		if (s3.listBuckets().buckets().stream().noneMatch(bucket -> bucket.name().equals(BUCKET))) {
			s3.createBucket(request -> request.bucket(BUCKET));
		}
		adapter = configuration.s3MediaStorageAdapter(s3, presigner, properties, environment);
		shortLivedAdapter = new S3MediaStorageAdapter(s3, presigner, new S3MediaStorageProperties(BUCKET, "eu-west-1",
				"media", "cdn.example.com", Duration.ofSeconds(1), null, URI.create(endpoint)));
	}

	@AfterAll
	static void disconnect() {
		if (System.getProperty("collectb.it.s3.endpoint") == null) {
			S3_SERVER.stop();
		}
		System.clearProperty("aws.accessKeyId");
		System.clearProperty("aws.secretAccessKey");
		if (presigner != null) {
			presigner.close();
		}
		if (s3 != null) {
			s3.close();
		}
	}

	@Test
	void aPresignedUploadWithTheReturnedHeadersIsAcceptedAndVerifiable() throws Exception {
		MediaUploadTicket ticket = adapter.createUpload(brand, "card.png", "image/png", CONTENT.length, sha256(CONTENT));

		assertThat(put(ticket, CONTENT).statusCode()).isEqualTo(200);

		StoredObject stat = adapter.stat(brand, ticket.objectKey()).orElseThrow();
		assertThat(stat.sizeBytes()).isEqualTo(CONTENT.length);
		assertThat(stat.contentType()).isEqualTo("image/png");
		assertThat(adapter.checksum(brand, ticket.objectKey())).isEqualTo(sha256(CONTENT));
		assertThat(adapter.checksum(brand, ticket.objectKey(), MediaChecksumAlgorithm.SHA_512))
				.isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-512").digest(CONTENT)));
		assertThat(adapter.resolveKey(brand, ticket.storageUri())).contains(ticket.objectKey());
		assertThat(adapter.resolveKey(brand, ticket.deliveryUri())).contains(ticket.objectKey());
	}

	@Test
	void aPresignedViewingUrlReturnsTheStoredObject() throws Exception {
		S3MediaStorageAdapter direct = new S3MediaStorageAdapter(s3, presigner, new S3MediaStorageProperties(BUCKET,
				"eu-west-1", "media", null, Duration.ofMinutes(5), null, endpointUri));
		MediaUploadTicket ticket = direct.createUpload(brand, "card.png", "image/png", CONTENT.length, sha256(CONTENT));
		assertThat(put(ticket, CONTENT).statusCode()).isEqualTo(200);

		var download = direct.createDownload(brand, ticket.objectKey());
		HttpResponse<byte[]> response = HTTP.send(HttpRequest.newBuilder(download.url()).GET().build(),
				HttpResponse.BodyHandlers.ofByteArray());

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(response.body()).isEqualTo(CONTENT);
	}

	@Test
	void aBodyThatDiffersFromTheSignedChecksumIsRefused() throws Exception {
		MediaUploadTicket ticket = adapter.createUpload(brand, "card.png", "image/png", CONTENT.length, sha256(CONTENT));
		byte[] other = "charizard holographic artwork".replace('c', 'x').getBytes(StandardCharsets.UTF_8);
		assertThat(other).hasSameSizeAs(CONTENT).isNotEqualTo(CONTENT);

		assertThat(put(ticket, other).statusCode()).isBetween(400, 499);
		assertThat(adapter.stat(brand, ticket.objectKey())).isEmpty();
	}

	@Test
	void aSecondUploadToTheSameKeyDoesNotOverwrite() throws Exception {
		MediaUploadTicket ticket = adapter.createUpload(brand, "card.png", "image/png", CONTENT.length, sha256(CONTENT));
		assertThat(put(ticket, CONTENT).statusCode()).isEqualTo(200);

		// 412 Precondition Failed on S3 (If-None-Match: *); the original object must be untouched either way
		assertThat(put(ticket, CONTENT).statusCode()).isIn(409, 412);
		assertThat(adapter.checksum(brand, ticket.objectKey())).isEqualTo(sha256(CONTENT));
	}

	@Test
	void anExpiredTicketIsRefused() throws Exception {
		MediaUploadTicket ticket = shortLivedAdapter.createUpload(brand, "card.png", "image/png", CONTENT.length,
				sha256(CONTENT));
		Thread.sleep(2500);

		assertThat(put(ticket, CONTENT).statusCode()).isBetween(400, 403);
		assertThat(adapter.stat(brand, ticket.objectKey())).isEmpty();
	}

	@Test
	void aBodyOfTheWrongLengthIsRefused() throws Exception {
		MediaUploadTicket ticket = adapter.createUpload(brand, "card.png", "image/png", CONTENT.length, sha256(CONTENT));
		byte[] longer = (new String(CONTENT, StandardCharsets.UTF_8) + "!").getBytes(StandardCharsets.UTF_8);

		assertThat(put(ticket, longer).statusCode()).isBetween(400, 499);
		assertThat(adapter.stat(brand, ticket.objectKey())).isEmpty();
	}

	@Test
	void serverSideStoreWritesOnceAndMissingObjectsAreReportedAsMissing() {
		StoredObject stored = adapter.store(brand, "card.png", "image/png",
				new java.io.ByteArrayInputStream(CONTENT), 1024);

		assertThat(stored.sha256()).isEqualTo(sha256(CONTENT));
		assertThat(adapter.checksum(brand, stored.objectKey())).isEqualTo(sha256(CONTENT));
		String missing = "brands/" + brand + "/media/" + UUID.randomUUID() + "/missing.png";
		assertThat(adapter.stat(brand, missing)).isEmpty();
		assertThatThrownBy(() -> adapter.checksum(brand, missing)).isInstanceOf(MediaObjectNotFoundException.class);
	}

	private static HttpResponse<String> put(MediaUploadTicket ticket, byte[] body) throws Exception {
		HttpRequest.Builder request = HttpRequest.newBuilder(ticket.uploadUrl())
				.PUT(HttpRequest.BodyPublishers.ofByteArray(body));
		ticket.requiredHeaders().forEach(request::header);
		return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
	}

	private static String sha256(byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}
}
