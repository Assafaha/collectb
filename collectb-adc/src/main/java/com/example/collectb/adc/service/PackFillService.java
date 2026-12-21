package com.example.collectb.adc.service;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.adc.entity.Adc;

/**
 * Turns a held, paid pack into the buyer's ADCs (PK-31). Contents come only from the seal check. Internal, with no
 * authorization of its own: the purchase flow decides that the buyer paid. Both operations run in the caller's
 * transaction.
 */
@Service
public class PackFillService {

	@PersistenceContext
	private EntityManager em;

	private final SealedPackReader sealed;
	private final EditionAllocationService editions;
	private final OwnershipLedgerService ownership;
	private final CardMetadataService cardMetadata;

	public PackFillService(SealedPackReader sealed, EditionAllocationService editions,
			OwnershipLedgerService ownership, CardMetadataService cardMetadata) {
		this.sealed = sealed;
		this.editions = editions;
		this.ownership = ownership;
		this.cardMetadata = cardMetadata;
	}

	/** For the checks before payment is taken. The result reveals contents: never show or log it. */
	@Transactional(propagation = Propagation.MANDATORY)
	public Set<UUID> heldTemplates(UUID packId, UUID orderId, UUID buyerCollectorId) {
		return sealed.verifiedContents(packId, orderId, buyerCollectorId).stream().map(PackDrawSeal.Item::templateId)
				.collect(Collectors.toSet());
	}

	/** Creates a pending ADC owned by the buyer for every card, and seals the pack. All or nothing. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void fill(UUID packId, UUID orderId, UUID buyerCollectorId) {
		// locks the pack, so two fills cannot both pass the status check
		List<PackDrawSeal.Item> items = sealed.verifiedContents(packId, orderId, buyerCollectorId);
		Object[] pack = (Object[]) em.createNativeQuery("SELECT pack_status, brand_id FROM pack WHERE pack_id = :p")
				.setParameter("p", packId).getSingleResult();
		if (!"HELD".equals(pack[0])) {
			throw new PackFillException(packId, PackFillException.Reason.PACK_NOT_HELD);
		}
		Instant now = Instant.now();
		for (PackDrawSeal.Item item : items) {
			Adc adc = Adc.pending(item.templateId(), (UUID) pack[1], buyerCollectorId, item.serial());
			em.persist(adc);
			em.flush();
			cardMetadata.reserve(adc.getAdcId(), adc.getBrandId()); // the card's public token, from birth (CAT-09)
			editions.attachFromPack(item.templateId(), item.serial(), packId, adc.getAdcId());
			ownership.openInitial(adc.getAdcId(), buyerCollectorId, null, now);
			em.createNativeQuery("INSERT INTO pack_adc (pack_id, position, adc_id) VALUES (:p, :o, :a)")
					.setParameter("p", packId).setParameter("o", item.position()).setParameter("a", adc.getAdcId())
					.executeUpdate();
		}
		em.createNativeQuery("UPDATE pack SET pack_status = 'SEALED', updated_at = now() WHERE pack_id = :p")
				.setParameter("p", packId).executeUpdate();
	}
}
