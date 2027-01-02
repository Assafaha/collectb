package com.example.collectb.catalog;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.collectb.catalog.service.MediaChecksumAlgorithm;
import com.example.collectb.catalog.service.MediaDownloadUrl;
import com.example.collectb.catalog.service.MediaObjectKeys;
import com.example.collectb.catalog.service.MediaObjectNotFoundException;
import com.example.collectb.catalog.service.MediaStorageException;
import com.example.collectb.catalog.service.MediaStoragePort;
import com.example.collectb.catalog.service.MediaUploadTicket;
import com.example.collectb.catalog.service.StoredObject;

import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ChecksumMode;
import software.amazon.awssdk.services.s3.model.ChecksumType;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

/**
 * {@link MediaStoragePort} on S3 with CloudFront delivery. Keys are brand-scoped and server-generated
 * ({@link MediaObjectKeys}), objects are written once ({@code If-None-Match: *}) and never overwritten, and uploads
 * from browsers use a presigned PUT whose length, content type and SHA-256 are signed, so S3 itself refuses a
 * different file. Credentials are never handled here; the SDK's default provider chain supplies them.
 *
 * <p>Presigned URLs are bearer credentials and are never logged.
 */
public class S3MediaStorageAdapter implements MediaStoragePort {

	private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-f]{64}");

	private final S3Client s3;
	private final S3Presigner presigner;
	private final String bucket;
	private final String prefix;
	private final String cloudfrontHost;
	private final Duration presignTtl;
	private final long maxUploadBytes;

	public S3MediaStorageAdapter(S3Client s3, S3Presigner presigner, S3MediaStorageProperties properties) {
		this.s3 = s3;
		this.presigner = presigner;
		this.bucket = properties.bucket().trim();
		this.prefix = properties.prefix();
		this.cloudfrontHost = properties.cloudfrontHost();
		this.presignTtl = properties.presignTtl();
		this.maxUploadBytes = properties.effectiveMaxUploadBytes();
	}

	@Override
	public long maxUploadBytes() {
		return maxUploadBytes;
	}

	@Override
	public StoredObject store(UUID brandId, String objectName, String contentType, InputStream content,
			long maxBytes) {
		if (content == null) {
			throw new IllegalArgumentException("content is required");
		}
		if (maxBytes <= 0) {
			throw new IllegalArgumentException("maxBytes must be positive");
		}
		return put(MediaObjectKeys.forBrand(brandId, objectName), contentType, content, maxBytes);
	}

	@Override
	public StoredObject storePrivate(UUID brandId, String objectName, String contentType, InputStream content,
			long maxBytes) {
		if (content == null) {
			throw new IllegalArgumentException("content is required");
		}
		if (maxBytes <= 0) {
			throw new IllegalArgumentException("maxBytes must be positive");
		}
		return put(MediaObjectKeys.forBrandPrivate(brandId, objectName), contentType, content, maxBytes);
	}

	@Override
	public byte[] readPrivate(UUID brandId, String objectKey, long maxBytes) {
		String key = MediaObjectKeys.requireOwnedByPrivate(brandId, objectKey);
		GetObjectRequest request = GetObjectRequest.builder().bucket(bucket).key(prefix + key).build();
		try (ResponseInputStream<GetObjectResponse> in = s3.getObject(request)) {
			byte[] bytes = in.readNBytes((int) Math.min(maxBytes, Integer.MAX_VALUE - 1) + 1);
			if (bytes.length > maxBytes) {
				throw new MediaStorageException("Object is larger than " + maxBytes + " bytes", null);
			}
			return bytes;
		} catch (S3Exception ex) {
			if (ex.statusCode() == 404) {
				throw new MediaObjectNotFoundException("No object " + key);
			}
			throw new MediaStorageException("Failed to read object", ex);
		} catch (IOException | SdkException ex) {
			throw new MediaStorageException("Failed to read object", ex);
		}
	}

	private StoredObject put(String key, String contentType, InputStream content, long maxBytes) {
		Path temp = null;
		try {
			temp = Files.createTempFile("collectb-upload-", ".tmp");
			MessageDigest digest = digest(MediaChecksumAlgorithm.SHA_256);
			long size;
			try (DigestInputStream in = new DigestInputStream(content, digest)) {
				size = copyLimited(in, temp, Math.min(maxBytes, maxUploadBytes));
			}
			if (size == 0) {
				throw new IllegalArgumentException("Media file must not be empty");
			}
			byte[] sha256 = digest.digest();
			PutObjectRequest request = PutObjectRequest.builder().bucket(bucket).key(prefix + key)
					.contentType(contentType).checksumSHA256(Base64.getEncoder().encodeToString(sha256))
					.ifNoneMatch("*").build();
			s3.putObject(request, RequestBody.fromFile(temp));
			return new StoredObject(key, storageUri(key), size, HexFormat.of().formatHex(sha256), contentType);
		} catch (IOException | SdkException ex) {
			throw new MediaStorageException("Failed to store media object", ex);
		} finally {
			deleteQuietly(temp);
		}
	}

	@Override
	public Optional<StoredObject> stat(UUID brandId, String objectKey) {
		String key = MediaObjectKeys.requireOwnedBy(brandId, objectKey);
		try {
			HeadObjectResponse head = s3.headObject(head(key, false));
			return Optional.of(new StoredObject(key, storageUri(key), head.contentLength(), null, head.contentType()));
		} catch (S3Exception ex) {
			if (ex.statusCode() == 404) {
				return Optional.empty();
			}
			throw new MediaStorageException("Failed to read media object metadata", ex);
		} catch (SdkException ex) {
			throw new MediaStorageException("Failed to read media object metadata", ex);
		}
	}

	@Override
	public String checksum(UUID brandId, String objectKey, MediaChecksumAlgorithm algorithm) {
		String key = MediaObjectKeys.requireOwnedBy(brandId, objectKey);
		try {
			if (algorithm == MediaChecksumAlgorithm.SHA_256) {
				HeadObjectResponse head = s3.headObject(head(key, true));
				// a full-object SHA-256 that S3 verified at upload time (the presigned PUT requires it)
				if (head.checksumSHA256() != null && head.checksumType() == ChecksumType.FULL_OBJECT) {
					return HexFormat.of().formatHex(Base64.getDecoder().decode(head.checksumSHA256()));
				}
			}
			return streamDigest(key, algorithm);
		} catch (S3Exception ex) {
			if (ex.statusCode() == 404) {
				throw new MediaObjectNotFoundException("No media object " + key);
			}
			throw new MediaStorageException("Failed to read media object", ex);
		} catch (SdkException | IOException | IllegalArgumentException ex) {
			throw new MediaStorageException("Failed to read media object", ex);
		}
	}

	@Override
	public Optional<String> resolveKey(UUID brandId, URI storageUri) {
		if (storageUri == null || storageUri.getScheme() == null || storageUri.getHost() == null
				|| storageUri.getRawUserInfo() != null || storageUri.getPort() != -1
				|| storageUri.getRawQuery() != null || storageUri.getRawFragment() != null
				|| storageUri.getPath() == null || !storageUri.getPath().startsWith("/")) {
			return Optional.empty();
		}
		String scheme = storageUri.getScheme().toLowerCase(Locale.ROOT);
		String host = storageUri.getHost().toLowerCase(Locale.ROOT);
		String path = storageUri.getPath().substring(1);
		if (scheme.equals("s3") && host.equals(bucket.toLowerCase(Locale.ROOT))) {
			return path.startsWith(prefix)
					? Optional.of(MediaObjectKeys.requireOwnedBy(brandId, path.substring(prefix.length())))
					: Optional.empty();
		}
		if (scheme.equals("https") && cloudfrontHost != null && host.equals(cloudfrontHost)) {
			// CloudFront's origin path is the key prefix, so the public path is the bare key
			return Optional.of(MediaObjectKeys.requireOwnedBy(brandId, path));
		}
		return Optional.empty();
	}

	@Override
	public URI readUri(UUID brandId, String objectKey) {
		return storageUri(MediaObjectKeys.requireOwnedBy(brandId, objectKey));
	}

	@Override
	public MediaDownloadUrl createDownload(UUID brandId, String objectKey) {
		String key = MediaObjectKeys.requireOwnedBy(brandId, objectKey);
		if (cloudfrontHost != null) {
			return new MediaDownloadUrl(deliveryUri(key), Instant.now().plus(presignTtl));
		}
		try {
			PresignedGetObjectRequest presigned = presigner.presignGetObject(GetObjectPresignRequest.builder()
					.signatureDuration(presignTtl)
					.getObjectRequest(GetObjectRequest.builder().bucket(bucket).key(prefix + key).build()).build());
			return new MediaDownloadUrl(URI.create(presigned.url().toString()), presigned.expiration());
		} catch (SdkException ex) {
			throw new MediaStorageException("Failed to create the viewing URL", ex);
		}
	}

	@Override
	public MediaUploadTicket createUpload(UUID brandId, String objectName, String contentType, long contentLength,
			String sha256Hex) {
		if (contentType == null || contentType.isBlank()) {
			throw new IllegalArgumentException("contentType is required");
		}
		if (contentLength <= 0 || contentLength > maxUploadBytes) {
			throw new IllegalArgumentException("contentLength must be between 1 and " + maxUploadBytes + " bytes");
		}
		if (sha256Hex == null || !SHA256_HEX.matcher(sha256Hex).matches()) {
			throw new IllegalArgumentException("sha256Hex must be a lowercase SHA-256 hex digest");
		}
		String key = MediaObjectKeys.forBrand(brandId, objectName);
		String checksumBase64 = Base64.getEncoder().encodeToString(HexFormat.of().parseHex(sha256Hex));
		PutObjectRequest put = PutObjectRequest.builder().bucket(bucket).key(prefix + key).contentType(contentType)
				.contentLength(contentLength).checksumSHA256(checksumBase64).ifNoneMatch("*").build();
		PresignedPutObjectRequest presigned;
		try {
			presigned = presigner.presignPutObject(
					PutObjectPresignRequest.builder().signatureDuration(presignTtl).putObjectRequest(put).build());
		} catch (SdkException ex) {
			throw new MediaStorageException("Failed to create the upload ticket", ex);
		}
		// The browser sets Host and Content-Length itself; everything else it must send exactly as listed.
		Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		presigned.signedHeaders().forEach((name, values) -> {
			if (!name.equalsIgnoreCase("host") && !name.equalsIgnoreCase("content-length")) {
				headers.put(name.toLowerCase(Locale.ROOT), String.join(",", values));
			}
		});
		headers.put("content-type", contentType);
		headers.put("x-amz-checksum-sha256", checksumBase64);
		headers.put("if-none-match", "*");
		return new MediaUploadTicket(key, storageUri(key), deliveryUri(key), URI.create(presigned.url().toString()),
				"PUT", Map.copyOf(headers), presigned.expiration());
	}

	private URI storageUri(String key) {
		return URI.create("s3://" + bucket + "/" + prefix + key);
	}

	private URI deliveryUri(String key) {
		return cloudfrontHost == null ? null : URI.create("https://" + cloudfrontHost + "/" + key);
	}

	private HeadObjectRequest head(String key, boolean withChecksum) {
		HeadObjectRequest.Builder builder = HeadObjectRequest.builder().bucket(bucket).key(prefix + key);
		return withChecksum ? builder.checksumMode(ChecksumMode.ENABLED).build() : builder.build();
	}

	private String streamDigest(String key, MediaChecksumAlgorithm algorithm) throws IOException {
		MessageDigest digest = digest(algorithm);
		GetObjectRequest request = GetObjectRequest.builder().bucket(bucket).key(prefix + key).build();
		try (ResponseInputStream<GetObjectResponse> in = s3.getObject(request)) {
			byte[] buffer = new byte[8192];
			int read;
			while ((read = in.read(buffer)) != -1) {
				digest.update(buffer, 0, read);
			}
		}
		return HexFormat.of().formatHex(digest.digest());
	}

	private static long copyLimited(InputStream in, Path temp, long maxBytes) throws IOException {
		long total = 0;
		byte[] buffer = new byte[8192];
		try (var out = Files.newOutputStream(temp)) {
			int read;
			while ((read = in.read(buffer)) != -1) {
				total += read;
				if (total > maxBytes) {
					throw new IllegalArgumentException("Media file exceeds the maximum size of " + maxBytes + " bytes");
				}
				out.write(buffer, 0, read);
			}
		}
		return total;
	}

	private static MessageDigest digest(MediaChecksumAlgorithm algorithm) {
		try {
			return MessageDigest.getInstance(algorithm.jcaName());
		} catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(algorithm.jcaName() + " is not available", ex);
		}
	}

	private static void deleteQuietly(Path path) {
		if (path != null) {
			try {
				Files.deleteIfExists(path);
			} catch (IOException ignored) {
				// best effort cleanup of the temporary upload copy
			}
		}
	}
}
