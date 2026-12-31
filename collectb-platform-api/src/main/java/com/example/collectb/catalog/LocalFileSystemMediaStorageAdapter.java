package com.example.collectb.catalog;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import com.example.collectb.catalog.service.InvalidMediaObjectKeyException;
import com.example.collectb.catalog.service.MediaChecksumAlgorithm;
import com.example.collectb.catalog.service.MediaObjectKeys;
import com.example.collectb.catalog.service.MediaObjectNotFoundException;
import com.example.collectb.catalog.service.MediaStorageException;
import com.example.collectb.catalog.service.MediaStoragePort;
import com.example.collectb.catalog.service.MediaUploadNotSupportedException;
import com.example.collectb.catalog.service.MediaUploadTicket;
import com.example.collectb.catalog.service.StoredObject;

/**
 * Development-only {@link MediaStoragePort} that keeps objects in a local directory. It exists only when
 * {@code collectb.media.storage.type=local} (set in the development profile file) and refuses to start unless the
 * {@code development} profile is active, or when a {@code prod}/{@code production} profile is. Its opaque
 * {@code local:} URIs are not registrable media references and expose no server path.
 */
@Component
@ConditionalOnProperty(name = "collectb.media.storage.type", havingValue = "local")
public class LocalFileSystemMediaStorageAdapter implements MediaStoragePort {

	private final Path root;
	private final Path realRoot;

	public LocalFileSystemMediaStorageAdapter(Environment environment,
			@Value("${collectb.media.storage.local.root:./target/dev-media}") String rootDirectory) {
		if (!environment.acceptsProfiles(Profiles.of("development"))
				|| environment.acceptsProfiles(Profiles.of("prod", "production"))) {
			throw new IllegalStateException(
					"The local media storage adapter is allowed only in the development profile, never Production");
		}
		try {
			this.root = Path.of(rootDirectory).toAbsolutePath().normalize();
			Files.createDirectories(root);
			this.realRoot = root.toRealPath();
		} catch (IOException ex) {
			throw new MediaStorageException("Cannot prepare local media storage directory", ex);
		}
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
		String key = MediaObjectKeys.forBrand(brandId, objectName);
		return write(brandId, key, contentType, content, maxBytes);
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
		return write(brandId, MediaObjectKeys.forBrandPrivate(brandId, objectName), contentType, content, maxBytes);
	}

	@Override
	public byte[] readPrivate(UUID brandId, String objectKey, long maxBytes) {
		MediaObjectKeys.requireOwnedByPrivate(brandId, objectKey);
		Path path = root.resolve(objectKey).normalize();
		if (!path.startsWith(root) || !isRegularFile(path)) {
			throw new MediaObjectNotFoundException("No object " + objectKey);
		}
		try {
			if (Files.size(path) > maxBytes) {
				throw new MediaStorageException("Object is larger than " + maxBytes + " bytes", null);
			}
			return Files.readAllBytes(path);
		} catch (IOException ex) {
			throw new MediaStorageException("Failed to read object", ex);
		}
	}

	private StoredObject write(UUID brandId, String key, String contentType, InputStream content, long maxBytes) {
		Path target = locateAny(brandId, key);
		Path temp = null;
		try {
			requireNearestExistingAncestorInsideRoot(target.getParent());
			Files.createDirectories(target.getParent());
			requireInsideRoot(target.getParent());
			temp = Files.createTempFile(target.getParent(), "upload-", ".tmp");
			MessageDigest digest = digest(MediaChecksumAlgorithm.SHA_256);
			long size;
			try (DigestInputStream in = new DigestInputStream(content, digest)) {
				size = copyLimited(in, temp, maxBytes);
			}
			if (size == 0) {
				throw new IllegalArgumentException("Media file must not be empty");
			}
			Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
			temp = null;
			return new StoredObject(key, opaqueUri(key), size, HexFormat.of().formatHex(digest.digest()), contentType);
		} catch (IOException ex) {
			throw new MediaStorageException("Failed to store media object", ex);
		} finally {
			deleteQuietly(temp);
		}
	}

	@Override
	public Optional<StoredObject> stat(UUID brandId, String objectKey) {
		Path path = locate(brandId, objectKey);
		if (!isRegularFile(path)) {
			return Optional.empty();
		}
		try {
			return Optional.of(new StoredObject(objectKey, opaqueUri(objectKey), Files.size(path), null, null));
		} catch (IOException ex) {
			throw new MediaStorageException("Failed to read media object metadata", ex);
		}
	}

	@Override
	public String checksum(UUID brandId, String objectKey, MediaChecksumAlgorithm algorithm) {
		Path path = locate(brandId, objectKey);
		if (!isRegularFile(path)) {
			throw new MediaObjectNotFoundException("No media object " + objectKey);
		}
		MessageDigest digest = digest(algorithm);
		try (InputStream in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
			byte[] buffer = new byte[8192];
			int read;
			while ((read = in.read(buffer)) != -1) {
				digest.update(buffer, 0, read);
			}
		} catch (IOException ex) {
			throw new MediaStorageException("Failed to read media object", ex);
		}
		return HexFormat.of().formatHex(digest.digest());
	}

	/** The development adapter has no direct-upload support; tests and tools use {@link #store}. */
	@Override
	public MediaUploadTicket createUpload(UUID brandId, String objectName, String contentType, long contentLength,
			String sha256Hex) {
		throw new MediaUploadNotSupportedException();
	}

	@Override
	public Optional<String> resolveKey(UUID brandId, URI storageUri) {
		if (storageUri == null || !"local".equalsIgnoreCase(storageUri.getScheme())
				|| storageUri.getRawAuthority() != null || storageUri.getRawQuery() != null
				|| storageUri.getRawFragment() != null || storageUri.getPath() == null
				|| !storageUri.getPath().startsWith("/")) {
			return Optional.empty();
		}
		return Optional.of(MediaObjectKeys.requireOwnedBy(brandId, storageUri.getPath().substring(1)));
	}

	@Override
	public URI readUri(UUID brandId, String objectKey) {
		locate(brandId, objectKey);
		return opaqueUri(objectKey);
	}

	/** {@code local:/brands/...}: identifies the object without revealing where the server keeps it. */
	private static URI opaqueUri(String objectKey) {
		return URI.create("local:/" + objectKey);
	}

	/** Like {@link #locate} but also accepts a key in the private area. */
	private Path locateAny(UUID brandId, String objectKey) {
		if (objectKey != null && objectKey.contains("/private/")) {
			MediaObjectKeys.requireOwnedByPrivate(brandId, objectKey);
			Path path = root.resolve(objectKey).normalize();
			if (!path.startsWith(root)) {
				throw new InvalidMediaObjectKeyException("Not a valid media object key");
			}
			return path;
		}
		return locate(brandId, objectKey);
	}

	/** Validates the key for the brand and resolves it strictly inside the storage root. */
	private Path locate(UUID brandId, String objectKey) {
		MediaObjectKeys.requireOwnedBy(brandId, objectKey);
		Path path = root.resolve(objectKey).normalize();
		if (!path.startsWith(root)) {
			throw new InvalidMediaObjectKeyException("Not a valid media object key");
		}
		return path;
	}

	/** Rejects a directory whose real location (after following symbolic links) is outside the storage root. */
	private void requireInsideRoot(Path directory) throws IOException {
		if (!directory.toRealPath().startsWith(realRoot)) {
			throw new InvalidMediaObjectKeyException("Not a valid media object key");
		}
	}

	/** Walks up to the first existing directory and rejects it if its real location is outside the root. */
	private void requireNearestExistingAncestorInsideRoot(Path directory) throws IOException {
		Path existing = directory;
		while (existing != null && !Files.exists(existing)) {
			existing = existing.getParent();
		}
		if (existing == null || !existing.toRealPath().startsWith(realRoot)) {
			throw new InvalidMediaObjectKeyException("Not a valid media object key");
		}
	}

	private boolean isRegularFile(Path path) {
		try {
			if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
				return false;
			}
			requireInsideRoot(path.getParent());
			return true;
		} catch (IOException | InvalidMediaObjectKeyException ex) {
			return false;
		}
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
				// best effort cleanup of a partial upload
			}
		}
	}
}
