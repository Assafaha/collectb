package com.example.collectb.vault;

import java.util.UUID;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.adc.service.OpenedPack;
import com.example.collectb.adc.service.PackNotOpenableException;
import com.example.collectb.adc.service.PackOpenService;
import com.example.collectb.collector.service.CollectorEligibilityPolicy;
import com.example.collectb.collector.service.CollectorEligibilityResult;
import com.example.collectb.commerce.service.SoldPackQueryService;
import com.example.collectb.outbox.model.EventType;
import com.example.collectb.outbox.service.OutboxWriter;

/** Opening a pack, composed from the Collector, Commerce and ADC contexts. */
@Service
public class PackOpeningService {

	static final EventType PACK_OPENED = new EventType("pack.opened", 1);

	private final CollectorEligibilityPolicy eligibility;
	private final SoldPackQueryService sales;
	private final PackOpenService packs;
	private final OutboxWriter outbox;

	public PackOpeningService(CollectorEligibilityPolicy eligibility, SoldPackQueryService sales,
			PackOpenService packs, OutboxWriter outbox) {
		this.eligibility = eligibility;
		this.sales = sales;
		this.packs = packs;
		this.outbox = outbox;
	}

	/** @param userId the authenticated user */
	@Transactional
	public OpenedPack open(UUID userId, UUID packId) {
		if (!(eligibility.evaluateByUserId(userId) instanceof CollectorEligibilityResult.Eligible collector)) {
			throw new AccessDeniedException("This account cannot open packs");
		}
		packs.requireHolder(packId, collector.collectorId());
		// the holder already sees this pack, so saying it cannot be opened reveals nothing
		SoldPackQueryService.Sale sale = sales.fulfilledSale(packId)
				.orElseThrow(() -> new PackNotOpenableException("This pack cannot be opened. Contact support."));
		OpenedPack opened = packs.open(packId, sale.orderId(), sale.buyerCollectorId(), collector.collectorId());
		if (opened.openedNow()) {
			outbox.append(PACK_OPENED, packId, new PackOpened(packId));
		}
		return opened;
	}
}
