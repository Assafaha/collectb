package com.example.collectb.adc.service;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.adc.entity.Adc;
import com.example.collectb.adc.model.IssuanceStatus;
import com.example.collectb.adc.model.OwnershipStatus;

/**
 * Takes a card away from its owner: shared by the refund of a pack and the cancelling of a direct issuance. The caller
 * has locked the card and decided that it may go. Internal, with no authorization of its own.
 */
@Service
public class CardCancellation {

	@PersistenceContext
	private EntityManager em;

	private final OwnershipLedgerService ownership;
	private final EditionAllocationService editions;
	private final DigitalPassportService passports;

	public CardCancellation(OwnershipLedgerService ownership, EditionAllocationService editions,
			DigitalPassportService passports) {
		this.ownership = ownership;
		this.editions = editions;
		this.passports = passports;
	}

	/**
	 * Cancels a card that has no token.
	 *
	 * @param reuseSerial whether the serial goes back to the pool; otherwise it is never used again
	 * @throws com.example.collectb.adc.model.AdcTransitionException the card is issued, or its mint is in flight
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void cancel(Adc card, boolean reuseSerial, Instant at) {
		card.transitionIssuance(IssuanceStatus.CANCELLED, null);
		em.flush();
		if (reuseSerial) {
			editions.release(card.getAdcId());
		}
		else {
			editions.retire(card.getAdcId());
		}
		withdraw(card.getAdcId(), at);
	}

	/** Revokes the registry entry and the passport, if there are any, and ends the ownership. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void withdraw(UUID adcId, Instant at) {
		em.createNativeQuery("UPDATE registry_entry SET registration_status = 'REVOKED' WHERE adc_id = :a")
				.setParameter("a", adcId).executeUpdate();
		passports.revoke(adcId);
		ownership.end(adcId, OwnershipStatus.REVOKED, at);
	}
}
