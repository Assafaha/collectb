package com.example.collectb.adc.service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.adc.entity.Adc;
import com.example.collectb.adc.entity.OwnershipRecord;
import com.example.collectb.adc.model.AssetStatus;
import com.example.collectb.adc.model.IssuanceStatus;
import com.example.collectb.adc.model.MintStatus;
import com.example.collectb.adc.model.OwnershipStatus;

/**
 * Voids a sealed pack for a refund (PK-35, PK-05): every card leaves its owner, all or nothing. A card whose mint was
 * never submitted is cancelled and its serial goes back to the pool; once a mint was submitted the serial is retired,
 * and a minted card is marked burned. Registry entry and passport are revoked. The tokens are burned later: the {@code pack_void} row is that intent (PK-34).
 * Internal, with no authorization of its own.
 */
@Service
public class PackVoidService {

	@PersistenceContext
	private EntityManager em;

	private final OwnershipLedgerService ownership;
	private final EditionAllocationService editions;
	private final DigitalPassportService passports;

	public PackVoidService(OwnershipLedgerService ownership, EditionAllocationService editions,
			DigitalPassportService passports) {
		this.ownership = ownership;
		this.editions = editions;
		this.passports = passports;
	}

	/**
	 * In the caller's transaction. Locks the pack row, then its ADCs, which minting must do too.
	 *
	 * @throws PackVoidException not sealed, ever transferred, not wholly the buyer's, or a card cannot be voided now
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void voidSealedPack(UUID packId, UUID buyerCollectorId) {
		List<?> status = em.createNativeQuery("SELECT pack_status FROM pack WHERE pack_id = :p FOR UPDATE")
				.setParameter("p", packId).getResultList();
		if (!status.contains("SEALED")) {
			throw new PackVoidException("Only a sealed pack can be refunded");
		}
		// even one that came back to the buyer (PK-05)
		if (!em.createNativeQuery("SELECT 1 FROM pack_transfer WHERE pack_id = :p LIMIT 1").setParameter("p", packId)
				.getResultList().isEmpty()) {
			throw new PackVoidException("This pack has been transferred, so it cannot be refunded");
		}
		List<?> ids = em.createNativeQuery("SELECT adc_id FROM pack_adc WHERE pack_id = :p ORDER BY adc_id",
				UUID.class).setParameter("p", packId).getResultList();
		if (ids.isEmpty()) {
			throw new PackVoidException("This pack has no cards to void");
		}
		List<Adc> cards = ids.stream().map(id -> em.find(Adc.class, id, LockModeType.PESSIMISTIC_WRITE)).toList();
		for (Adc card : cards) {
			requireVoidable(card, buyerCollectorId);
		}
		Instant now = Instant.now();
		boolean tokens = false;
		for (Adc card : cards) {
			UUID adcId = card.getAdcId();
			if (card.getMintStatus() == MintStatus.CONFIRMED) {
				card.transitionAsset(AssetStatus.BURNED);
				em.flush();
				editions.retire(adcId);
				tokens = true;
			}
			else {
				boolean neverSubmitted = card.getMintStatus() == MintStatus.NOT_SUBMITTED;
				card.transitionIssuance(IssuanceStatus.CANCELLED, null);
				em.flush();
				if (neverSubmitted) {
					editions.release(adcId);
				}
				else {
					editions.retire(adcId);
				}
			}
			em.createNativeQuery("UPDATE registry_entry SET registration_status = 'REVOKED' WHERE adc_id = :a")
					.setParameter("a", adcId).executeUpdate();
			passports.revoke(adcId);
			ownership.end(adcId, OwnershipStatus.REVOKED, now);
		}
		em.createNativeQuery("UPDATE pack SET pack_status = 'VOIDED', updated_at = now() WHERE pack_id = :p")
				.setParameter("p", packId).executeUpdate();
		em.createNativeQuery("INSERT INTO pack_void (pack_id, chain_status) VALUES (:p, :s)")
				.setParameter("p", packId).setParameter("s", tokens ? "PENDING" : "NOT_REQUIRED").executeUpdate();
	}

	private void requireVoidable(Adc card, UUID buyerCollectorId) {
		Optional<OwnershipRecord> owner = ownership.currentOwner(card.getAdcId());
		if (owner.isEmpty() || !owner.get().getCollectorId().equals(buyerCollectorId)) {
			throw new PackVoidException("This pack is no longer wholly the buyer's");
		}
		// a frozen card may be under dispute, where refunding would risk paying twice
		if (owner.get().getStatus() != OwnershipStatus.ACTIVE || card.getAssetStatus() != AssetStatus.ACTIVE
				|| card.getIssuanceStatus() == IssuanceStatus.CANCELLED) {
			throw new PackVoidException("A card in this pack is frozen or otherwise held");
		}
		if (card.getMintStatus() == MintStatus.SUBMITTED
				|| card.getMintStatus() == MintStatus.CONFIRMED && card.getIssuanceStatus() != IssuanceStatus.ISSUED) {
			throw new PackVoidException("The pack is still being confirmed. Try again later.");
		}
	}
}
