package com.example.collectb.commerce;

import com.example.collectb.adc.service.PackFillException;
import com.example.collectb.adc.service.PackFillService;
import com.example.collectb.adc.service.PackIntegrityException;
import com.example.collectb.commerce.service.PackFillRejectedException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.collectb.adc.service.PackDraw;
import com.example.collectb.adc.service.PackHoldService;
import com.example.collectb.adc.service.PackVoidException;
import com.example.collectb.adc.service.PackVoidService;
import com.example.collectb.adc.service.PackSlotUnfillableException;
import com.example.collectb.commerce.service.PackInventoryPort;
import com.example.collectb.commerce.service.PackNotRefundableException;
import com.example.collectb.commerce.service.PackOfferPort;
import com.example.collectb.commerce.service.PackSoldOutException;

@Component
public class PackInventoryAdapter implements PackInventoryPort {

	private final PackHoldService packs;
	private final PackFillService fills;
	private final PackVoidService voids;

	public PackInventoryAdapter(PackHoldService packs, PackFillService fills, PackVoidService voids) {
		this.packs = packs;
		this.fills = fills;
		this.voids = voids;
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

	@Override
	public void voidForRefund(UUID packId, UUID buyerCollectorId) {
		try {
			voids.voidSealedPack(packId, buyerCollectorId);
		}
		catch (PackVoidException ex) {
			throw new PackNotRefundableException(ex.getMessage());
		}
	}

	@Override
	public void fill(UUID packId, UUID orderId, UUID buyerCollectorId) {
		try {
			fills.fill(packId, orderId, buyerCollectorId);
		}
		catch (PackIntegrityException ex) {
			// a missing key can be put back; everything else needs a person
			throw new PackFillRejectedException(ex.reason().name(),
					ex.reason() != PackIntegrityException.Reason.UNKNOWN_KEY, ex);
		}
		catch (PackFillException ex) {
			throw new PackFillRejectedException(ex.reason().name(), true, ex);
		}
	}
}
