package com.example.collectb.commerce.service;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Reserving and giving back a pack's contents, implemented in the Platform API over the ADC module. Commerce only ever
 * learns the pack id: contents stay hidden. Both run in the caller's transaction.
 */
public interface PackInventoryPort {

	/**
	 * The pack is sealed to this order and buyer.
	 *
	 * @throws PackSoldOutException nothing was reserved; the transaction must roll back
	 */
	UUID hold(UUID orderId, UUID buyerCollectorId, UUID packDefinitionId, UUID brandId, List<PackOfferPort.Slot> slots,
			Map<UUID, List<UUID>> pools);

	void release(UUID packId);

	/**
	 * Turns a paid pack into the buyer's ADCs and seals it. All or nothing.
	 *
	 * @throws PackFillRejectedException the pack cannot be filled as it is
	 */
	void fill(UUID packId, UUID orderId, UUID buyerCollectorId);

	/**
	 * Takes a sealed pack back for a refund: every card leaves the buyer. All or nothing.
	 *
	 * @throws PackNotRefundableException the pack cannot be voided
	 */
	void voidForRefund(UUID packId, UUID buyerCollectorId);
}
