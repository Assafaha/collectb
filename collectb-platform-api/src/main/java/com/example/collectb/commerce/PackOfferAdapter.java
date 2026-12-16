package com.example.collectb.commerce;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.collectb.commerce.service.PackNotOfferableException;
import com.example.collectb.commerce.service.PackOfferPort;
import com.example.collectb.commerce.service.PackSoldOutException;
import com.example.collectb.pack.service.PackOfferabilityService;
import com.example.collectb.pack.service.PackOfferabilityService.Offerability;

@Component
public class PackOfferAdapter implements PackOfferPort {

	private final PackOfferabilityService offers;

	public PackOfferAdapter(PackOfferabilityService offers) {
		this.offers = offers;
	}

	@Override
	public Offer lockOffer(UUID packDefinitionId) {
		var offer = offers.lockOffer(packDefinitionId);
		if (offer.offerability() == Offerability.SOLD_OUT) {
			throw new PackSoldOutException();
		}
		if (offer.offerability() != Offerability.OFFERABLE) {
			throw new PackNotOfferableException(offer.offerability().name());
		}
		return new Offer(offer.brandId(), offer.priceMinor(), offer.currency(), offer.slots().stream()
				.map(slot -> new Slot(slot.packSlotId(), slot.itemCount(), slot.options().stream()
						.map(o -> new Option(o.rarityId(), o.weightBp())).toList()))
				.toList(), offer.pools(), offer.maxPerCollector());
	}
}
