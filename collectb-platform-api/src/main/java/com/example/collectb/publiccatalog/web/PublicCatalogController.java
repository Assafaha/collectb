package com.example.collectb.publiccatalog.web;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import com.example.collectb.brand.service.ActiveBrand;
import com.example.collectb.brand.service.ActiveBrandDirectory;
import com.example.collectb.brand.web.PublicBrandResponse;
import com.example.collectb.catalog.service.MediaDownloadNotSupportedException;
import com.example.collectb.catalog.service.InvalidMediaObjectKeyException;
import com.example.collectb.catalog.service.MediaDownloadUrl;
import com.example.collectb.catalog.service.MediaStorageException;
import com.example.collectb.catalog.service.MediaStorageNotConfiguredException;
import com.example.collectb.catalog.service.PublishedCatalogService;
import com.example.collectb.catalog.service.PublishedCollection;
import com.example.collectb.catalog.service.PublishedTemplate;
import com.example.collectb.catalog.service.PublishedTemplateSort;

/**
 * The public catalog (R-13), readable signed out: active brands, their released collections, published templates and
 * artwork. One rule covers every route, so anything not visible is the same 404 and is left out of lists.
 *
 * <p>
 * Artwork is reached only through a visible template: no route takes a media asset id or an object key.
 */
@RestController
@RequestMapping("/api/v1/catalog")
public class PublicCatalogController {

	static final int MAX_PAGE_SIZE = 100;
	static final int MAX_SEARCH_LENGTH = 100;

	private final ActiveBrandDirectory brands;
	private final PublishedCatalogService catalog;

	public PublicCatalogController(ActiveBrandDirectory brands, PublishedCatalogService catalog) {
		this.brands = brands;
		this.catalog = catalog;
	}

	/** With {@code q}: the brands whose own name, or one of whose released collections' names, contains it. */
	@GetMapping("/brands")
	public PublicPageResponse<PublicBrandResponse> brands(@RequestParam(defaultValue = "") String q,
			@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
		requirePage(page, size);
		String search = search(q);
		return PublicPageResponse.from(search.isEmpty() ? brands.page(page, size)
				: brands.search(search, catalog.brandsWithCollectionNamed(search), page, size),
				PublicCatalogController::toResponse);
	}

	@GetMapping("/brands/{brandId}")
	public PublicBrandResponse brand(@PathVariable UUID brandId) {
		return toResponse(visibleBrand(brandId));
	}

	@GetMapping("/brands/{brandId}/collections")
	public PublicPageResponse<PublicCollectionResponse> collections(@PathVariable UUID brandId,
			@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size) {
		requirePage(page, size);
		String search = search(q);
		visibleBrand(brandId);
		return PublicPageResponse.from(catalog.collections(brandId, search, page, size), PublicCollectionResponse::from);
	}

	@GetMapping("/collections/{collectionId}")
	public PublicCollectionResponse collection(@PathVariable UUID collectionId) {
		return PublicCollectionResponse.from(visibleCollection(collectionId));
	}

	@GetMapping("/collections/{collectionId}/templates")
	public PublicPageResponse<PublicTemplateResponse> templates(@PathVariable UUID collectionId,
			@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "") String rarity,
			@RequestParam(defaultValue = "SET") PublishedTemplateSort sort, @RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size) {
		requirePage(page, size);
		String search = search(q);
		String level = search(rarity);
		PublishedCollection collection = visibleCollection(collectionId);
		return PublicPageResponse.from(catalog.templates(collection, search, level, sort, page, size),
				PublicTemplateResponse::from);
	}

	/** The rarities the published templates of a collection use, highest first. */
	@GetMapping("/collections/{collectionId}/rarities")
	public List<String> rarities(@PathVariable UUID collectionId) {
		return catalog.rarities(visibleCollection(collectionId));
	}

	@GetMapping("/templates/{templateId}")
	public PublicTemplateResponse template(@PathVariable UUID templateId) {
		return PublicTemplateResponse.from(visibleTemplate(templateId));
	}

	/** Redirects to a delivery URL, after checking again that the template is visible. */
	@GetMapping("/templates/{templateId}/media")
	public ResponseEntity<Void> media(@PathVariable UUID templateId) {
		MediaDownloadUrl download = catalog.artwork(visibleTemplate(templateId))
				.orElseThrow(NotVisibleException::new);
		return ResponseEntity.status(HttpStatus.FOUND).location(download.url()).build();
	}

	private ActiveBrand visibleBrand(UUID brandId) {
		return brands.find(brandId).orElseThrow(NotVisibleException::new);
	}

	private PublishedCollection visibleCollection(UUID collectionId) {
		PublishedCollection collection = catalog.collection(collectionId).orElseThrow(NotVisibleException::new);
		visibleBrand(collection.brandId());
		return collection;
	}

	private PublishedTemplate visibleTemplate(UUID templateId) {
		PublishedTemplate template = catalog.template(templateId).orElseThrow(NotVisibleException::new);
		visibleBrand(template.brandId());
		return template;
	}

	private static void requirePage(int page, int size) {
		if (size < 1 || size > MAX_PAGE_SIZE || page < 0 || (long) page * size > Integer.MAX_VALUE) {
			throw new BadPageException();
		}
	}

	/** Text typed by a visitor: trimmed, and short enough to be a name. */
	private static String search(String text) {
		String trimmed = text.strip();
		// PostgreSQL refuses a null character, which would otherwise surface as a server error
		if (trimmed.length() > MAX_SEARCH_LENGTH || trimmed.indexOf(0) >= 0) {
			throw new BadSearchException();
		}
		return trimmed;
	}

	private static PublicBrandResponse toResponse(ActiveBrand brand) {
		return new PublicBrandResponse(brand.brandId(), brand.brandCode(), brand.name(), brand.description());
	}

	private static final class NotVisibleException extends RuntimeException {
	}

	private static final class BadPageException extends RuntimeException {
	}

	private static final class BadSearchException extends RuntimeException {
	}

	// a stored reference that is not a valid object key is, to the public, artwork that is not there
	@ExceptionHandler({ NotVisibleException.class, InvalidMediaObjectKeyException.class })
	ResponseEntity<String> handleNotVisible() {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Not found");
	}

	// handled here because the error page is not public: a signed-out visitor would otherwise get a 401
	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	ResponseEntity<String> handleBadValue() {
		return ResponseEntity.badRequest().body("Invalid request value");
	}

	@ExceptionHandler(BadPageException.class)
	ResponseEntity<String> handleBadPage() {
		return ResponseEntity.badRequest().body("page must be 0 or more and size between 1 and " + MAX_PAGE_SIZE);
	}

	@ExceptionHandler(BadSearchException.class)
	ResponseEntity<String> handleBadSearch() {
		return ResponseEntity.badRequest().body("A search may be at most " + MAX_SEARCH_LENGTH + " characters");
	}

	@ExceptionHandler(MediaDownloadNotSupportedException.class)
	ResponseEntity<String> handleNoViewing() {
		return ResponseEntity.status(HttpStatus.NOT_IMPLEMENTED).body("Media cannot be viewed from this storage");
	}

	// storage messages can name buckets or keys, so an anonymous caller gets a fixed one
	@ExceptionHandler({ MediaStorageNotConfiguredException.class, MediaStorageException.class })
	ResponseEntity<String> handleStorageUnavailable() {
		return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("Media is not available");
	}

	/** A page of public results, with the same shape as the Vault's. */
	public record PublicPageResponse<T>(List<T> items, int page, int size, long totalItems, int totalPages) {

		static <S, T> PublicPageResponse<T> from(Page<S> found, Function<S, T> mapper) {
			return new PublicPageResponse<>(found.stream().map(mapper).toList(), found.getNumber(), found.getSize(),
					found.getTotalElements(), found.getTotalPages());
		}
	}
}
