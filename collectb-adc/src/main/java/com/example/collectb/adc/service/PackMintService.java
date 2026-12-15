package com.example.collectb.adc.service;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.adc.entity.Adc;
import com.example.collectb.adc.model.IssuanceStatus;
import com.example.collectb.adc.model.MintStatus;

/**
 * The ADC context's side of minting a filled pack (PK-34): it keeps the attempt rows ({@code pack_mint}) and the
 * cards' mint status, and knows nothing of the chain or custody; the platform API composes it with both. Internal,
 * with no authorization of its own.
 *
 * <p>Like {@link PackVoidService} every method that changes cards locks the pack row first, then the cards in id
 * order, and rechecks that the pack is still sealed. Cards are marked SUBMITTED before the chain is called, so a void
 * is refused while a mint is in flight and never releases the serial of a card that may already have a token.
 * Applying the chain's answer is idempotent per card: a card already in the target state is left alone, so a repeated
 * or partial answer settles every card exactly once.
 */
@Service
public class PackMintService {

	/** Attempts per pack, the first included; then the pack stays as it is for an operator. */
	public static final int MAX_ATTEMPTS = 3;

	/** One card of an attempt, with what is sent to the chain. */
	public record MintCard(UUID adcId, String issuanceHash, String passportHash) {
	}

	/** An open attempt. */
	public record OpenAttempt(UUID packId, int attempt, String key, String status) {
	}

	/** What the chain said about one card. */
	public enum Outcome {
		CONFIRMED, FAILED, OPEN
	}

	private static final SecureRandom RANDOM = new SecureRandom();

	@PersistenceContext
	private EntityManager em;

	/** Starts the first attempt for a sealed pack; a repeat, or a pack that is not sealed, does nothing. */
	@Transactional
	public void request(UUID packId) {
		List<?> status = em.createNativeQuery("SELECT pack_status FROM pack WHERE pack_id = :p FOR UPDATE")
				.setParameter("p", packId).getResultList();
		if (!status.contains("SEALED")) {
			return;
		}
		em.createNativeQuery("""
				INSERT INTO pack_mint (pack_id, attempt, idempotency_key) VALUES (:p, 1, :k)
				ON CONFLICT DO NOTHING
				""").setParameter("p", packId).setParameter("k", key(packId, 1)).executeUpdate();
	}

	@Transactional(readOnly = true)
	public List<OpenAttempt> openAttempts(int limit) {
		List<?> rows = em.createNativeQuery("""
				SELECT pack_id, attempt, idempotency_key, mint_status FROM pack_mint
				WHERE mint_status IN ('PENDING', 'SUBMITTING', 'SUBMITTED') ORDER BY updated_at LIMIT :n
				""").setParameter("n", limit).getResultList();
		List<OpenAttempt> result = new ArrayList<>();
		for (Object row : rows) {
			Object[] r = (Object[]) row;
			result.add(new OpenAttempt((UUID) r[0], ((Number) r[1]).intValue(), (String) r[2], (String) r[3]));
		}
		return result;
	}

	/** The collector the pack's ADCs were issued to, whose wallet receives the tokens. */
	@Transactional(readOnly = true)
	public Optional<UUID> recipient(UUID packId) {
		List<?> rows = em.createNativeQuery("SELECT a.initial_collector_id FROM pack_adc p JOIN adc a "
				+ "ON a.adc_id = p.adc_id WHERE p.pack_id = :p ORDER BY p.position LIMIT 1")
				.setParameter("p", packId).getResultList();
		return rows.isEmpty() ? Optional.empty() : Optional.of((UUID) rows.get(0));
	}

	/**
	 * PENDING to SUBMITTING: stores salt, registry entry and hashes of the cards to mint, marks them SUBMITTED, and
	 * returns them in pack order. An attempt that finds the pack no longer sealed is CANCELLED and returns nothing.
	 * Repeating it for an attempt that is already SUBMITTING or later returns the same cards.
	 */
	@Transactional
	public List<MintCard> prepare(UUID packId, int attempt) {
		List<?> status = em.createNativeQuery("SELECT pack_status FROM pack WHERE pack_id = :p FOR UPDATE")
				.setParameter("p", packId).getResultList();
		String state = (String) em.createNativeQuery("SELECT mint_status FROM pack_mint WHERE pack_id = :p AND attempt = :a "
				+ "FOR UPDATE").setParameter("p", packId).setParameter("a", attempt).getResultList().stream()
				.findFirst().orElse(null);
		if (state == null) {
			return List.of();
		}
		if (!state.equals("PENDING")) {
			return state.equals("SUBMITTING") || state.equals("SUBMITTED") ? cards(packId, attempt) : List.of();
		}
		if (!status.contains("SEALED")) {
			setStatus(packId, attempt, "CANCELLED");
			return List.of();
		}
		// cards locked in id order (the order of the void), their pack position kept separately
		List<?> rows = em.createNativeQuery("""
				SELECT p.adc_id, p.position FROM pack_adc p JOIN adc a ON a.adc_id = p.adc_id
				WHERE p.pack_id = :p AND (:attempt = 1 OR a.mint_status = 'FAILED') ORDER BY p.adc_id
				""").setParameter("p", packId).setParameter("attempt", attempt).getResultList();
		int position = 0;
		List<Adc> locked = new ArrayList<>();
		Map<UUID, Integer> positions = new java.util.HashMap<>();
		for (Object row : rows) {
			Object[] r = (Object[]) row;
			locked.add(em.find(Adc.class, r[0], LockModeType.PESSIMISTIC_WRITE));
			positions.put((UUID) r[0], ((Number) r[1]).intValue());
		}
		if (locked.stream().anyMatch(card -> card.getIssuanceStatus() != IssuanceStatus.PENDING_ISSUANCE)) {
			setStatus(packId, attempt, "CANCELLED"); // a card was cancelled or issued some other way: nothing to mint
			return List.of();
		}
		for (Adc card : locked) {
			card.transitionMint(MintStatus.SUBMITTED);
			ensureRegistryEntry(card);
			em.createNativeQuery("INSERT INTO pack_mint_item (pack_id, attempt, adc_id, position) VALUES (:p, :a, :c, :n)")
					.setParameter("p", packId).setParameter("a", attempt).setParameter("c", card.getAdcId())
					.setParameter("n", positions.get(card.getAdcId())).executeUpdate();
			position++;
		}
		if (position == 0) {
			setStatus(packId, attempt, "CONFIRMED");
			return List.of();
		}
		setStatus(packId, attempt, "SUBMITTING");
		em.flush();
		return cards(packId, attempt);
	}

	/** The cards of an attempt with their hashes, in pack order. */
	@Transactional(readOnly = true)
	public List<MintCard> cards(UUID packId, int attempt) {
		List<?> rows = em.createNativeQuery("""
				SELECT i.adc_id, r.authenticity_hash FROM pack_mint_item i JOIN registry_entry r ON r.adc_id = i.adc_id
				WHERE i.pack_id = :p AND i.attempt = :a ORDER BY i.position
				""").setParameter("p", packId).setParameter("a", attempt).getResultList();
		List<MintCard> cards = new ArrayList<>();
		for (Object row : rows) {
			Object[] r = (Object[]) row;
			cards.add(new MintCard((UUID) r[0], (String) r[1], MintHashes.passport((UUID) r[0], (String) r[1])));
		}
		return cards;
	}

	/** Cancels a PENDING attempt whose pack is no longer sealed, without needing a wallet; true if it did. */
	@Transactional
	public boolean cancelUnlessSealed(UUID packId, int attempt) {
		List<?> status = em.createNativeQuery("SELECT pack_status FROM pack WHERE pack_id = :p FOR UPDATE")
				.setParameter("p", packId).getResultList();
		if (status.contains("SEALED")) {
			return false;
		}
		return em.createNativeQuery("UPDATE pack_mint SET mint_status = 'CANCELLED', updated_at = now() WHERE pack_id = :p "
				+ "AND attempt = :a AND mint_status = 'PENDING'").setParameter("p", packId)
				.setParameter("a", attempt).executeUpdate() > 0;
	}

	/** Moves an attempt that could not progress to the back of the queue, so it cannot starve the others. */
	@Transactional
	public void touch(UUID packId, int attempt) {
		em.createNativeQuery("UPDATE pack_mint SET updated_at = now() WHERE pack_id = :p AND attempt = :a")
				.setParameter("p", packId).setParameter("a", attempt).executeUpdate();
	}

	/** SUBMITTING to SUBMITTED, once the chain accepted the batch. */
	@Transactional
	public void submitted(UUID packId, int attempt) {
		em.createNativeQuery("UPDATE pack_mint SET mint_status = 'SUBMITTED', updated_at = now() WHERE pack_id = :p "
				+ "AND attempt = :a AND mint_status = 'SUBMITTING'").setParameter("p", packId)
				.setParameter("a", attempt).executeUpdate();
	}

	/**
	 * Applies what the chain said about the cards of an attempt, idempotently. When no card is still open the attempt
	 * is CONFIRMED (all confirmed) or FAILED; a failed attempt is followed by a new one for the failed cards, up to
	 * {@link #MAX_ATTEMPTS}. A card may be called FAILED only when no token can still appear (the caller's rule).
	 */
	@Transactional
	public void apply(UUID packId, int attempt, Map<UUID, Outcome> outcomes) {
		em.createNativeQuery("SELECT 1 FROM pack WHERE pack_id = :p FOR UPDATE").setParameter("p", packId)
				.getResultList();
		String state = (String) em.createNativeQuery("SELECT mint_status FROM pack_mint WHERE pack_id = :p AND attempt = :a "
				+ "FOR UPDATE").setParameter("p", packId).setParameter("a", attempt).getResultList().stream()
				.findFirst().orElse(null);
		if (!"SUBMITTING".equals(state) && !"SUBMITTED".equals(state)) {
			return; // a late answer for an attempt that is already settled or replaced
		}
		// only the cards for which this is still the latest attempt
		List<?> ids = em.createNativeQuery("""
				SELECT i.adc_id FROM pack_mint_item i WHERE i.pack_id = :p AND i.attempt = :a
				AND NOT EXISTS (SELECT 1 FROM pack_mint_item j WHERE j.adc_id = i.adc_id AND j.attempt > i.attempt)
				ORDER BY i.adc_id
				""", UUID.class).setParameter("p", packId).setParameter("a", attempt).getResultList();
		boolean open = false;
		boolean failed = false;
		for (Object id : ids) {
			Adc card = em.find(Adc.class, id, LockModeType.PESSIMISTIC_WRITE);
			Outcome outcome = outcomes.getOrDefault(card.getAdcId(), Outcome.OPEN);
			if (outcome == Outcome.CONFIRMED && card.getMintStatus() == MintStatus.SUBMITTED) {
				card.transitionMint(MintStatus.CONFIRMED);
			}
			else if (outcome == Outcome.FAILED && card.getMintStatus() == MintStatus.SUBMITTED) {
				card.transitionMint(MintStatus.FAILED);
			}
			if (card.getMintStatus() == MintStatus.CONFIRMED && card.getIssuanceStatus() == IssuanceStatus.PENDING_ISSUANCE) {
				card.transitionIssuance(IssuanceStatus.ISSUED, null);
			}
			// what the cards are now decides the attempt, not what this answer happened to say
			if (card.getMintStatus() == MintStatus.FAILED) {
				failed = true;
			}
			else if (card.getMintStatus() != MintStatus.CONFIRMED || card.getIssuanceStatus() != IssuanceStatus.ISSUED) {
				open = true;
			}
		}
		em.flush();
		if (open) {
			return;
		}
		if (!failed) {
			setStatus(packId, attempt, "CONFIRMED");
			return;
		}
		setStatus(packId, attempt, "FAILED");
		if (attempt < MAX_ATTEMPTS) {
			em.createNativeQuery("INSERT INTO pack_mint (pack_id, attempt, idempotency_key) VALUES (:p, :a, :k)")
					.setParameter("p", packId).setParameter("a", attempt + 1).setParameter("k", key(packId, attempt + 1))
					.executeUpdate();
		}
	}

	private void ensureRegistryEntry(Adc card) {
		List<?> existing = em.createNativeQuery("SELECT 1 FROM registry_entry WHERE adc_id = :a")
				.setParameter("a", card.getAdcId()).getResultList();
		if (!existing.isEmpty()) {
			return; // a retry keeps its salt and hash, so the same content goes to the chain
		}
		byte[] salt = new byte[32];
		RANDOM.nextBytes(salt);
		String hash = MintHashes.issuance(card.getAdcId(), card.getBrandId(), card.getTemplateId(), card.getSerial(), salt);
		em.createNativeQuery("INSERT INTO registry_entry (adc_id, authenticity_hash, proof_salt) VALUES (:a, :h, :s)")
				.setParameter("a", card.getAdcId()).setParameter("h", hash).setParameter("s", salt).executeUpdate();
	}

	private void setStatus(UUID packId, int attempt, String status) {
		em.createNativeQuery("UPDATE pack_mint SET mint_status = :s, updated_at = now() WHERE pack_id = :p AND attempt = :a")
				.setParameter("s", status).setParameter("p", packId).setParameter("a", attempt).executeUpdate();
	}

	static String key(UUID packId, int attempt) {
		return attempt == 1 ? "pack-mint:" + packId : "pack-mint:" + packId + ":" + attempt;
	}
}
