package com.example.collectb.adc.service;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.adc.entity.Adc;
import com.example.collectb.adc.service.PackMintService.MintCard;

/**
 * What proves a card: its registry entry with the private salt, and the first version of its passport. Their hashes go to
 * the chain with the mint (D-04). Shared by the pack mint and direct issuance. Internal, with no authorization of its own.
 */
@Service
public class CardProofService {

	private static final SecureRandom RANDOM = new SecureRandom();

	@PersistenceContext
	private EntityManager em;

	private final DigitalPassportService passports;

	public CardProofService(DigitalPassportService passports) {
		this.passports = passports;
	}

	/**
	 * Stores the proof of a card the caller has locked or just created. A repeat keeps what is stored, so a retried mint
	 * sends the same hashes.
	 *
	 * @throws IllegalStateException what is stored does not belong to this card
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void ensure(Adc card) {
		passports.createInitial(card.getAdcId(), ensureRegistryEntry(card));
	}

	/**
	 * The cards with the hashes a mint sends, in the order of their ids.
	 *
	 * @throws IllegalStateException a card has no proof, or its registry entry and passport do not match
	 */
	@Transactional(readOnly = true)
	public List<MintCard> mintCards(Collection<UUID> adcIds) {
		if (adcIds.isEmpty()) {
			return List.of();
		}
		List<?> rows = em.createNativeQuery("""
				SELECT a.adc_id, r.authenticity_hash, CAST(v.snapshot_hash AS text),
					CAST(v.snapshot AS jsonb) ->> 'issuanceHash' FROM adc a
				LEFT JOIN registry_entry r ON r.adc_id = a.adc_id
				LEFT JOIN digital_passport p ON p.adc_id = a.adc_id
				LEFT JOIN digital_passport_version v ON v.passport_id = p.passport_id AND v.version_number = 1
				WHERE a.adc_id IN (:ids) ORDER BY a.adc_id
				""").setParameter("ids", adcIds).getResultList();
		List<MintCard> cards = new ArrayList<>();
		for (Object row : rows) {
			Object[] r = (Object[]) row;
			if (r[1] == null || !r[1].equals(r[3])) {
				throw new IllegalStateException("ADC " + r[0] + " has no registry entry with a passport that matches it");
			}
			cards.add(new MintCard((UUID) r[0], (String) r[1], (String) r[2]));
		}
		return cards;
	}

	/** The card's issuance hash. An entry that is already there must be this card's own: its hash goes to the chain for good. */
	private String ensureRegistryEntry(Adc card) {
		List<?> existing = em.createNativeQuery("SELECT authenticity_hash, proof_salt FROM registry_entry WHERE adc_id = :a")
				.setParameter("a", card.getAdcId()).getResultList();
		if (!existing.isEmpty()) {
			Object[] entry = (Object[]) existing.get(0);
			if (entry[1] == null || !MintHashes.issuance(card.getAdcId(), card.getBrandId(), card.getTemplateId(),
					card.getSerial(), (byte[]) entry[1]).equals(entry[0])) {
				throw new IllegalStateException("The registry entry of card " + card.getAdcId() + " does not match the card");
			}
			return (String) entry[0]; // a retry keeps its salt and hash, so the same content goes to the chain
		}
		byte[] salt = new byte[32];
		RANDOM.nextBytes(salt);
		String hash = MintHashes.issuance(card.getAdcId(), card.getBrandId(), card.getTemplateId(), card.getSerial(), salt);
		em.createNativeQuery("INSERT INTO registry_entry (adc_id, authenticity_hash, proof_salt) VALUES (:a, :h, :s)")
				.setParameter("a", card.getAdcId()).setParameter("h", hash).setParameter("s", salt).executeUpdate();
		return hash;
	}
}
