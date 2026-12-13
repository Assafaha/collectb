package com.example.collectb.commerce;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.collectb.adc.service.PackDraw;
import com.example.collectb.adc.service.PackHoldService;
import com.example.collectb.adc.service.PackSlotUnfillableException;
import com.example.collectb.commerce.service.PackInventoryPort;
import com.example.collectb.commerce.service.PackOfferPort;
import com.example.collectb.commerce.service.PackSoldOutException;

@Component
public class PackInventoryAdapter implements PackInventoryPort {

	private final PackHoldService packs;

	public PackInventoryAdapter(PackHoldService packs) {
		this.packs = packs;
	}

	@Override
	public UUID hold(UUID orderId, UUID buyerCollectorId, UUID packDefinitionId, UUID brandId,
			List<PackOfferPort.Slot> slots, Map<UUID, List<UUID>> pools) {
		try {
			return packs.hold(orderId, buyerCollectorId, packDefinitionId, brandId, slots.stream()
					.map(slot -> new PackDraw.DrawSlot(slot.packSlotId(), slot.itemCount(), slot.options().stream()
							.map(o -> new PackDraw.Option(o.rarityId(), o.weightBp())).toList()))
					.toList(), pools);
		}
		catch (PackSlotUnfillableException ex) {
			throw new PackSoldOutException();
		}
	}

	@Override
	public void release(UUID packId) {
		packs.release(packId);
	}
}
