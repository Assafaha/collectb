package com.example.collectb.commerce;

import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.collectb.adc.service.PackFillService;
import com.example.collectb.adc.service.PackIntegrityException;
import com.example.collectb.commerce.service.BuyerNotEligibleException;
import com.example.collectb.commerce.service.CheckoutBuyerPolicy;
import com.example.collectb.commerce.service.CheckoutRecheckPort;
import com.example.collectb.commerce.service.PurchaseCheckUnavailableException;
import com.example.collectb.commerce.service.PurchaseNotAllowedException;
import com.example.collectb.pack.service.PackBrandPolicy;
import com.example.collectb.pack.service.PackCatalogPolicy;
import com.example.collectb.pack.service.PackOfferabilityService;

/** Buyer, brand, set and held cards, asked again of their owning modules. */
@Component
public class CheckoutRecheckAdapter implements CheckoutRecheckPort {

	private final CheckoutBuyerPolicy buyers;
	private final PackBrandPolicy brands;
	private final PackOfferabilityService offers;
	private final PackCatalogPolicy catalog;
	private final PackFillService packs;

	public CheckoutRecheckAdapter(CheckoutBuyerPolicy buyers, PackBrandPolicy brands, PackOfferabilityService offers,
			PackCatalogPolicy catalog, PackFillService packs) {
		this.buyers = buyers;
		this.brands = brands;
		this.offers = offers;
		this.catalog = catalog;
		this.packs = packs;
	}

	@Override
	public void requireStillSellable(UUID orderId, UUID packId, UUID buyerCollectorId, UUID brandId,
			UUID packDefinitionId) {
		try {
			buyers.requireEligible(buyerCollectorId);
		}
		catch (BuyerNotEligibleException ex) {
			throw new PurchaseNotAllowedException(orderId);
		}
		if (!brands.isBrandActive(brandId) || !offers.isSetAvailable(packDefinitionId)) {
			throw new PurchaseNotAllowedException(orderId);
		}
		Set<UUID> held;
		try {
			held = packs.heldTemplates(packId, orderId, buyerCollectorId);
		}
		catch (PackIntegrityException ex) {
			if (ex.reason() == PackIntegrityException.Reason.UNKNOWN_KEY) {
				throw new PurchaseCheckUnavailableException(orderId);
			}
			throw new PurchaseNotAllowedException(orderId);
		}
		if (!catalog.stillPublished(brandId, held).containsAll(held)) {
			throw new PurchaseNotAllowedException(orderId);
		}
	}
}
