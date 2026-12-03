package com.example.collectb.catalog.service;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.catalog.entity.MediaAsset;
import com.example.collectb.catalog.repository.MediaAssetRepository;
import com.example.collectb.catalog.web.CreateMediaAssetRequest;
import com.example.collectb.catalog.web.CreateMediaUploadRequest;

@Service
public class MediaAssetService {

	private static final String BRAND_SCOPE = "@brandScopeAuthorizationService.hasBrandRole(authentication, "
			+ "#brandId, 'BRAND_ADMIN', 'BRAND_EDITOR')";

	/** Media types a brand may upload (no SVG: it can carry scripts). */
	private static final Set<String> ALLOWED_UPLOAD_CONTENT_TYPES = new TreeSet<>(List.of("image/png",
			"image/jpeg", "image/webp", "image/gif", "video/mp4", "video/webm", "model/gltf-binary"));

	private final MediaAssetRepository mediaAssetRepository;
	private final BrandCatalogPolicy brandCatalogPolicy;
	private final ObjectProvider<MediaStoragePort> mediaStorage;

	public MediaAssetService(MediaAssetRepository mediaAssetRepository, BrandCatalogPolicy brandCatalogPolicy,
			ObjectProvider<MediaStoragePort> mediaStorage) {
		this.mediaAssetRepository = mediaAssetRepository;
		this.brandCatalogPolicy = brandCatalogPolicy;
		this.mediaStorage = mediaStorage;
	}

	@PreAuthorize("hasAuthority('MEDIA_ASSET:READ') and "
			+ "@brandScopeAuthorizationService.hasBrandRole(authentication, #brandId, "
			+ "'BRAND_ADMIN', 'BRAND_EDITOR', 'BRAND_VIEWER')")
	@Transactional(readOnly = true)
	public List<MediaAsset> list(UUID brandId) {
		return mediaAssetRepository.findByBrandIdOrderByCreatedAtDesc(brandId);
	}

	/**
	 * Registers a reference to an object that already exists in platform media storage. The object must exist and
	 * its content must match the supplied checksum. Not transactional on purpose: hashing the object must not hold
	 * a database connection; the single save is atomic by itself.
	 */
	@PreAuthorize("hasAuthority('MEDIA_ASSET:UPLOAD') and " + BRAND_SCOPE)
	public MediaAsset register(UUID brandId, CreateMediaAssetRequest request, Authentication authentication) {
		brandCatalogPolicy.requireActiveBrand(brandId);
		MediaStoragePort storage = mediaStorage.getIfAvailable();
		if (storage == null) {
			throw new MediaStorageNotConfiguredException();
		}
		String assetType = required(request.assetType(), "assetType", 30);
		URI parsedStorageUri = parseUri(request.storageUri(), "storageUri");
		String objectKey = storage.resolveKey(brandId, parsedStorageUri).orElseThrow(() -> new IllegalArgumentException(
				"storageUri does not refer to an object in the platform media storage; upload the file first"));
		// store the adapter's canonical URI, so differently spelled URIs of one object are the same registration
		String storageUri = storage.readUri(brandId, objectKey).toString();
		String cdnUri = request.cdnUri() == null || request.cdnUri().isBlank()
				? null : validateHttpsUri(request.cdnUri(), "cdnUri");
		String checksum = required(request.checksum(), "checksum", 128).toLowerCase(Locale.ROOT);
		if (!checksum.matches("[0-9a-f]{64}|[0-9a-f]{128}")) {
			throw new IllegalArgumentException("checksum must be a SHA-256 or SHA-512 hex digest");
		}
		if (request.fileSizeBytes() != null && request.fileSizeBytes() <= 0) {
			throw new IllegalArgumentException("fileSizeBytes must be positive");
		}
		if (request.contentType() != null && request.contentType().length() > 100) {
			throw new IllegalArgumentException("contentType must not exceed 100 characters");
		}
		if (mediaAssetRepository.existsByBrandIdAndStorageUri(brandId, storageUri)) {
			throw new IllegalArgumentException("A media asset with this storageUri is already registered");
		}
		StoredObject stored = storage.stat(brandId, objectKey).orElseThrow(
				() -> new IllegalArgumentException("No object exists in media storage for this storageUri"));
		if (stored.sizeBytes() > storage.maxUploadBytes()) {
			throw new IllegalArgumentException("The object in media storage exceeds the maximum size of "
					+ storage.maxUploadBytes() + " bytes");
		}
		if (request.contentType() != null && stored.contentType() != null
				&& !request.contentType().equalsIgnoreCase(stored.contentType())) {
			throw new IllegalArgumentException("contentType does not match the object in media storage");
		}
		if (request.fileSizeBytes() != null && request.fileSizeBytes() != stored.sizeBytes()) {
			throw new IllegalArgumentException("fileSizeBytes does not match the object in media storage");
		}
		String actualChecksum;
		try {
			actualChecksum = storage.checksum(brandId, objectKey, MediaChecksumAlgorithm.fromHexDigest(checksum));
		} catch (MediaObjectNotFoundException ex) {
			throw new IllegalArgumentException("No object exists in media storage for this storageUri");
		}
		if (!checksum.equals(actualChecksum)) {
			throw new IllegalArgumentException("checksum does not match the object in media storage");
		}
		try {
			return mediaAssetRepository.save(new MediaAsset(brandId, assetType, storageUri, cdnUri,
					request.contentType(), checksum, request.fileSizeBytes(), CatalogActor.userId(authentication)));
		} catch (DataIntegrityViolationException ex) {
			// a concurrent registration of the same object won the unique constraint
			throw new IllegalArgumentException("A media asset with this storageUri is already registered");
		}
	}

	/** A short-lived URL to display the asset's file; 404 for an unknown or another brand's asset. */
	@PreAuthorize("hasAuthority('MEDIA_ASSET:READ') and "
			+ "@brandScopeAuthorizationService.hasBrandRole(authentication, #brandId, "
			+ "'BRAND_ADMIN', 'BRAND_EDITOR', 'BRAND_VIEWER')")
	@Transactional(readOnly = true)
	public MediaDownloadUrl contentUrl(UUID brandId, UUID mediaAssetId) {
		MediaAsset asset = mediaAssetRepository.findByMediaAssetIdAndBrandId(mediaAssetId, brandId)
				.orElseThrow(() -> new MediaAssetNotFoundException("Media asset not found for this brand"));
		MediaStoragePort storage = mediaStorage.getIfAvailable();
		if (storage == null) {
			throw new MediaStorageNotConfiguredException();
		}
		String objectKey = storage.resolveKey(brandId, URI.create(asset.getStorageUri()))
				.orElseThrow(MediaDownloadNotSupportedException::new);
		return storage.createDownload(brandId, objectKey);
	}

	/**
	 * Issues a direct-upload ticket for a file the brand is about to upload. The key is always generated for the
	 * brand in the path; the file is registered afterwards with {@link #register}, which verifies it.
	 */
	@PreAuthorize("hasAuthority('MEDIA_ASSET:UPLOAD') and " + BRAND_SCOPE)
	public MediaUploadTicket createUpload(UUID brandId, CreateMediaUploadRequest request) {
		brandCatalogPolicy.requireActiveBrand(brandId);
		MediaStoragePort storage = mediaStorage.getIfAvailable();
		if (storage == null) {
			throw new MediaStorageNotConfiguredException();
		}
		String fileName = required(request.fileName(), "fileName", 100);
		String contentType = required(request.contentType(), "contentType", 100).toLowerCase(Locale.ROOT);
		if (!ALLOWED_UPLOAD_CONTENT_TYPES.contains(contentType)) {
			throw new IllegalArgumentException("contentType must be one of " + ALLOWED_UPLOAD_CONTENT_TYPES);
		}
		if (request.sizeBytes() == null || request.sizeBytes() <= 0 || request.sizeBytes() > storage.maxUploadBytes()) {
			throw new IllegalArgumentException(
					"sizeBytes must be between 1 and " + storage.maxUploadBytes() + " bytes");
		}
		String checksum = required(request.checksum(), "checksum", 64).toLowerCase(Locale.ROOT);
		if (!checksum.matches("[0-9a-f]{64}")) {
			throw new IllegalArgumentException("checksum must be the SHA-256 hex digest of the file");
		}
		return storage.createUpload(brandId, fileName, contentType, request.sizeBytes(), checksum);
	}

	@Transactional(readOnly = true)
	public MediaAsset requireForBrand(UUID mediaAssetId, UUID brandId) {
		return mediaAssetRepository.findByMediaAssetIdAndBrandId(mediaAssetId, brandId)
				.orElseThrow(() -> new MediaAssetNotFoundException(
						"No media asset " + mediaAssetId + " for brand " + brandId));
	}

	private static URI parseUri(String value, String field) {
		String normalized = required(value, field, 2048);
		try {
			return URI.create(normalized);
		} catch (IllegalArgumentException ex) {
			throw new IllegalArgumentException(field + " must be a valid absolute URI", ex);
		}
	}

	private static String validateHttpsUri(String value, String field) {
		String normalized = required(value, field, 2048);
		try {
			URI uri = URI.create(normalized);
			if (uri.getScheme() == null || !uri.getScheme().equalsIgnoreCase("https") || uri.getHost() == null) {
				throw new IllegalArgumentException(field + " must be an absolute HTTPS URI");
			}
			return uri.toString();
		} catch (IllegalArgumentException ex) {
			if (ex.getMessage() != null && ex.getMessage().startsWith(field + " ")) {
				throw ex;
			}
			throw new IllegalArgumentException(field + " must be a valid absolute URI", ex);
		}
	}

	private static String required(String value, String field, int maxLength) {
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException(field + " is required");
		}
		String normalized = value.trim();
		if (normalized.length() > maxLength) {
			throw new IllegalArgumentException(field + " must not exceed " + maxLength + " characters");
		}
		return normalized;
	}
}
