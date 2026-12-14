package com.example.collectb.vault;

import java.util.Optional;
import java.util.UUID;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.adc.service.PackNotTransferableException;
import com.example.collectb.adc.service.PackOpenService;
import com.example.collectb.adc.service.PackTransfer;
import com.example.collectb.adc.service.PackTransferConflictException;
import com.example.collectb.adc.service.PackTransferService;
import com.example.collectb.collector.service.CollectorEligibilityPolicy;
import com.example.collectb.collector.service.CollectorEligibilityResult;
import com.example.collectb.commerce.service.SoldPackQueryService;
import com.example.collectb.outbox.model.EventType;
import com.example.collectb.outbox.service.OutboxWriter;

/** Moving a sealed pack to another collector (PK-33), composed from the Collector, Commerce and ADC contexts. */
@Service
public class PackTransferringService {

	static final EventType PACK_TRANSFERRED = new EventType("pack.transferred", 1);

	private final CollectorEligibilityPolicy eligibility;
	private final SoldPackQueryService sales;
	private final PackOpenService packs;
	private final PackTransferService transfers;
	private final OutboxWriter outbox;

	public PackTransferringService(CollectorEligibilityPolicy eligibility, SoldPackQueryService sales,
			PackOpenService packs, PackTransferService transfers, OutboxWriter outbox) {
		this.eligibility = eligibility;
		this.sales = sales;
		this.packs = packs;
		this.transfers = transfers;
		this.outbox = outbox;
	}

	/**
	 * @param userId         the authenticated user, the sender
	 * @param idempotencyKey not blank, at most 100 characters; a repeat returns the first result
	 * @throws IllegalArgumentException the sender named themselves
	 */
	@Transactional
	public PackTransfer transfer(UUID userId, UUID packId, UUID recipientCollectorId, String idempotencyKey) {
		if (!(eligibility.evaluateByUserId(userId) instanceof CollectorEligibilityResult.Eligible sender)) {
			throw new AccessDeniedException("This account cannot transfer packs");
		}
		if (sender.collectorId().equals(recipientCollectorId)) {
			throw new IllegalArgumentException("A pack cannot be transferred to yourself");
		}
		// before every other check: after a transfer the sender no longer holds the pack, and a repeat must still answer
		Optional<PackTransfer> made = transfers.claimKey(sender.collectorId(), idempotencyKey);
		if (made.isPresent()) {
			if (!made.get().packId().equals(packId) || !made.get().toCollectorId().equals(recipientCollectorId)) {
				throw new PackTransferConflictException();
			}
			return made.get();
		}
		packs.requireHolder(packId, sender.collectorId());
		// lock order: the sale, then the pack
		if (sales.fulfilledSale(packId).isEmpty()) {
			throw new PackNotTransferableException();
		}
		transfers.requireTransferable(packId, sender.collectorId());
		// only now, so that only someone who can really give this pack away learns anything about the recipient
		if (!(eligibility.evaluate(recipientCollectorId) instanceof CollectorEligibilityResult.Eligible)) {
			throw new PackRecipientNotEligibleException();
		}
		PackTransfer transfer = transfers.transfer(packId, sender.collectorId(), recipientCollectorId,
				idempotencyKey);
		outbox.append(PACK_TRANSFERRED, packId, new PackTransferred(packId, transfer.transferId()));
		return transfer;
	}
}
