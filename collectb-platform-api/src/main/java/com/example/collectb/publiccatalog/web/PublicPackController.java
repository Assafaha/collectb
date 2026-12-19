package com.example.collectb.publiccatalog.web;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.example.collectb.brand.service.ActiveBrand;
import com.example.collectb.brand.service.ActiveBrandDirectory;
import com.example.collectb.catalog.service.PublishedCatalogService;
import com.example.collectb.catalog.service.PublishedCollection;
import com.example.collectb.pack.service.PackOfferabilityService;

/**
 * The packs on sale, readable signed out (PK-53): price, size and odds, never templates or stock. A pack is listed only
 * when it can be filled now and its brand and set are publicly visible. Working that out reads every frozen template, and
 * anyone may ask, so the answer is kept for a short while.
 */
@RestController
@RequestMapping("/api/v1/catalog")
public class PublicPackController {

	static final int MAX_PACKS = 50;
	private static final int FIRST_WAIT_SECONDS = 5;
	private static final Logger log = LoggerFactory.getLogger(PublicPackController.class);

	public record PublicPack(UUID packId, String name, UUID brandId, String brandName, UUID collectionId,
			String collectionName,
			long priceMinor, String currency, int cardCount, Instant saleEndsAt,
			List<PackOfferabilityService.OfferedSlot> slots) {
	}

	public record PublicPacks(List<PublicPack> items) {
	}

	private record Cached(Instant until, PublicPacks packs) {
	}

	private final PackOfferabilityService offers;
	private final ActiveBrandDirectory brands;
	private final PublishedCatalogService catalog;
	private final Duration keep;
	private final ReentrantLock refreshing = new ReentrantLock();
	private volatile Cached cached;

	public PublicPackController(PackOfferabilityService offers, ActiveBrandDirectory brands,
			PublishedCatalogService catalog, @Value("${collectb.catalog.public-packs-cache:PT30S}") Duration keep) {
		this.offers = offers;
		this.brands = brands;
		this.catalog = catalog;
		this.keep = keep;
	}

	/**
	 * One request at a time works the list out; the others get the previous one and never queue on it. Only before there
	 * is a first list do they wait, briefly. If working it out fails, the previous list stays for another period.
	 */
	@GetMapping("/packs")
	public PublicPacks packs() throws InterruptedException {
		Cached current = cached;
		if (current != null && Instant.now().isBefore(current.until())) {
			return current.packs();
		}
		boolean mine = current == null ? refreshing.tryLock(FIRST_WAIT_SECONDS, TimeUnit.SECONDS) : refreshing.tryLock();
		if (!mine) {
			if (current != null) {
				return current.packs();
			}
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Try again shortly");
		}
		try {
			current = cached;
			if (current == null || !Instant.now().isBefore(current.until())) {
				current = refresh(current);
				cached = current;
			}
			return current.packs();
		}
		finally {
			refreshing.unlock();
		}
	}

	private Cached refresh(Cached previous) {
		try {
			PublicPacks packs = new PublicPacks(offers
					.offers(MAX_PACKS, setId -> catalog.collection(setId).isPresent()).stream().flatMap(this::publicPack)
					.toList());
			// from now, not from before the work, or a slow list would be stale as soon as it is made
			return new Cached(Instant.now().plus(keep), packs);
		}
		catch (RuntimeException ex) {
			if (previous == null) {
				throw ex;
			}
			log.warn("Could not refresh the packs on sale", ex);
			return new Cached(Instant.now().plus(keep), previous.packs());
		}
	}

	private Stream<PublicPack> publicPack(PackOfferabilityService.Offer offer) {
		ActiveBrand brand = brands.find(offer.brandId()).orElse(null);
		PublishedCollection set = catalog.collection(offer.collectionId()).orElse(null);
		return brand == null || set == null ? Stream.empty()
				: Stream.of(new PublicPack(offer.packId(), offer.name(), offer.brandId(), brand.name(), offer.collectionId(),
						set.name(),
						offer.priceMinor(), offer.currency(), offer.cardCount(), offer.saleEndsAt(), offer.slots()));
	}
}
