package com.example.collectb.adc.service;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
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

	@org.springframework.beans.factory.annotation.Autowired
	private CardMetadataService cardMetadata;

	@org.springframework.beans.factory.annotation.Autowired
	private DigitalPassportService passports;

	@org.springframework.beans.factory.annotation.Autowired
	private EditionAllocationService editions;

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

	/**
	 * Writes any metadata file the pack's cards still lack and says whether every card has one (CAT-09). The caller mints only
	 * when it does, so a minted card always has its file and hash. Calls the storage, so not inside a transaction.
	 */
	public boolean ensureCardFiles(UUID packId) {
		return cardMetadata.ensureGenerated(packId);
	}

	/** The collector the pack's ADCs were issued to, whose wallet receives the tokens. */
	@Transactional(readOnly = true)
	public Optional<UUID> recipient(UUID packId) {
		List<?> rows = em.createNativeQuery("SELECT a.initial_collector_id FROM pack_adc p JOIN adc a "
				+ "ON a.adc_id = p.adc_id WHERE p.pack_id = :p ORDER BY p.position LIMIT 1")
				.setParameter("p", packId).getResultList();
		return rows.isEmpty() ? Optional.empty() : Optional.of((UUID) rows.get(0));
	}

	/** The collectors the given cards were first issued to; a card that is not known adds nothing. */
	public Set<UUID> initialCollectors(Collection<UUID> adcIds) {
		if (adcIds.isEmpty()) {
			return Set.of();
		}
		Set<UUID> collectors = new HashSet<>();
		for (Object id : em.createNativeQuery("SELECT DISTINCT initial_collector_id FROM adc WHERE adc_id IN (:adcs)")
				.setParameter("adcs", adcIds).getResultList()) {
			collectors.add((UUID) id);
		}
		return collectors;
	}

	/**
	 * PENDING to SUBMITTING: stores salt, registry entry and first passport of the cards to mint, marks them SUBMITTED,
	 * and returns them in the order of {@link #cards}. An attempt that finds the pack no longer sealed is CANCELLED and returns nothing.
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
		// cards locked in id order (the order of the void)
		List<?> rows = em.createNativeQuery("""
				SELECT p.adc_id FROM pack_adc p JOIN adc a ON a.adc_id = p.adc_id
				WHERE p.pack_id = :p AND (:attempt = 1 OR a.mint_status IN ('NOT_SUBMITTED', 'FAILED')) ORDER BY p.adc_id
				""", UUID.class).setParameter("p", packId).setParameter("attempt", attempt).getResultList();
		List<Adc> locked = new ArrayList<>();
		for (Object id : rows) {
			locked.add(em.find(Adc.class, id, LockModeType.PESSIMISTIC_WRITE));
		}
		if (locked.stream().anyMatch(card -> card.getIssuanceStatus() != IssuanceStatus.PENDING_ISSUANCE)) {
			setStatus(packId, attempt, "CANCELLED"); // a card was cancelled or issued some other way: nothing to mint
			return List.of();
		}
		for (Adc card : locked) {
			card.transitionMint(MintStatus.SUBMITTED);
			passports.createInitial(card.getAdcId(), ensureRegistryEntry(card));
			em.createNativeQuery("INSERT INTO pack_mint_item (pack_id, attempt, adc_id) VALUES (:p, :a, :c)")
					.setParameter("p", packId).setParameter("a", attempt).setParameter("c", card.getAdcId())
					.executeUpdate();
		}
		if (locked.isEmpty()) {
			setStatus(packId, attempt, "CONFIRMED");
			return List.of();
		}
		setStatus(packId, attempt, "SUBMITTING");
		em.flush();
		return cards(packId, attempt);
	}

	/**
	 * The cards of an attempt with their hashes, ordered by their random ids and never by the draw: the chain numbers
	 * tokens in batch order, so the order of the draw would show which slot, and so which rarity odds, each token of a
	 * sealed pack came from.
	 */
	@Transactional(readOnly = true)
	public List<MintCard> cards(UUID packId, int attempt) {
		List<?> rows = em.createNativeQuery("""
				SELECT i.adc_id, r.authenticity_hash, CAST(v.snapshot_hash AS text),
					CAST(v.snapshot AS jsonb) ->> 'issuanceHash' FROM pack_mint_item i
				LEFT JOIN registry_entry r ON r.adc_id = i.adc_id
				LEFT JOIN digital_passport p ON p.adc_id = i.adc_id
				LEFT JOIN digital_passport_version v ON v.passport_id = p.passport_id AND v.version_number = 1
				WHERE i.pack_id = :p AND i.attempt = :a ORDER BY i.adc_id
				""").setParameter("p", packId).setParameter("a", attempt).getResultList();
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
		em.createNativeQuery("UPDATE pack_mint SET mint_status = 'SUBMITTED', updated_at = now(), progressed_at = now(), stuck_at = NULL, stuck_reason = NULL WHERE pack_id = :p "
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
		boolean moved = false;
		for (Object id : ids) {
			Adc card = em.find(Adc.class, id, LockModeType.PESSIMISTIC_WRITE);
			Outcome outcome = outcomes.getOrDefault(card.getAdcId(), Outcome.OPEN);
			if (outcome == Outcome.CONFIRMED && card.getMintStatus() == MintStatus.SUBMITTED) {
				card.transitionMint(MintStatus.CONFIRMED);
				moved = true;
			}
			else if (outcome == Outcome.FAILED && card.getMintStatus() == MintStatus.SUBMITTED) {
				card.transitionMint(MintStatus.FAILED);
				moved = true;
			}
			if (card.getMintStatus() == MintStatus.CONFIRMED && card.getIssuanceStatus() == IssuanceStatus.PENDING_ISSUANCE) {
				card.transitionIssuance(IssuanceStatus.ISSUED, null);
				editions.confirm(card.getAdcId()); // the serial is taken for good (D-01)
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
			if (moved) {
				setStatus(packId, attempt, state);
			}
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

	/** An attempt that was just flagged for an operator. */
	public record StuckAttempt(UUID packId, int attempt, String status, String reason) {
	}

	/**
	 * Flags, and returns, the attempts that newly need an operator: an open attempt that has not moved for
	 * {@code after}, and a failed last attempt that no automatic retry follows. Only of sealed packs. The status is not
	 * changed, so a slow attempt is still polled and can still confirm; moving clears the flag.
	 */
	@Transactional
	public List<StuckAttempt> markStuck(Duration after) {
		List<?> rows = em.createNativeQuery("""
				WITH flagged AS (
					UPDATE pack_mint m SET stuck_at = now(),
						stuck_reason = CASE WHEN m.mint_status = 'FAILED' THEN 'ATTEMPTS_EXHAUSTED' ELSE 'NO_PROGRESS' END
					FROM pack p
					WHERE p.pack_id = m.pack_id AND p.pack_status = 'SEALED' AND m.stuck_at IS NULL
					AND ((m.mint_status IN ('PENDING', 'SUBMITTING', 'SUBMITTED')
							AND m.progressed_at < now() - make_interval(secs => :seconds))
						OR (m.mint_status = 'FAILED' AND m.attempt >= :max AND NOT EXISTS
							(SELECT 1 FROM pack_mint l WHERE l.pack_id = m.pack_id AND l.attempt > m.attempt)))
					RETURNING m.pack_id, m.attempt, m.mint_status, m.stuck_reason)
				SELECT * FROM flagged
				""").setParameter("seconds", (double) after.toSeconds()).setParameter("max", MAX_ATTEMPTS)
				.getResultList();
		List<StuckAttempt> result = new ArrayList<>();
		for (Object row : rows) {
			Object[] r = (Object[]) row;
			result.add(new StuckAttempt((UUID) r[0], ((Number) r[1]).intValue(), (String) r[2], (String) r[3]));
		}
		return result;
	}

	/** What an operator's release has to fence: the attempt's key, for the pack's cards that have no token. */
	public record Releasable(String key, List<UUID> cards) {
	}

	/**
	 * Checks that an operator may release the attempt (the latest one of a sealed pack, stuck and not yet accepted by
	 * the chain) and records the request with the operator and the reason. Committed before the caller fences the key,
	 * so a release is never without its audit row, however it is finished. An attempt that is already RELEASED passes
	 * and records nothing, so a repeat is harmless.
	 *
	 * @throws PackMintNotFoundException no such attempt
	 * @throws PackMintConflictException it may not be released
	 */
	@Transactional
	public Releasable requestRelease(UUID packId, int attempt, UUID userId, String reason) {
		Attempt found = lockLatest(packId, attempt);
		Releasable releasable = new Releasable(found.key(), unmintedCards(packId));
		if (found.status().equals("RELEASED")) {
			return releasable;
		}
		if (!found.sealed()) {
			throw new PackMintConflictException("The pack is no longer sealed");
		}
		if (!found.status().equals("PENDING") && !found.status().equals("SUBMITTING")) {
			throw new PackMintConflictException("Only an attempt the chain has not accepted can be released; this one is "
					+ found.status());
		}
		if (!found.stuck()) {
			throw new PackMintConflictException("This attempt is not stuck");
		}
		record(packId, attempt, "RELEASE_REQUESTED", userId, reason);
		return releasable;
	}

	/** Whether an operator asked for this attempt to be released. */
	@Transactional(readOnly = true)
	public boolean releaseRequested(UUID packId, int attempt) {
		return !em.createNativeQuery("SELECT 1 FROM pack_mint_operator_action WHERE pack_id = :p AND attempt = :a "
				+ "AND action = 'RELEASE_REQUESTED' LIMIT 1").setParameter("p", packId).setParameter("a", attempt)
				.getResultList().isEmpty();
	}

	/** The pack's cards that are not minted. */
	@Transactional(readOnly = true)
	public List<UUID> unmintedCards(UUID packId) {
		List<?> ids = em.createNativeQuery("""
				SELECT p.adc_id FROM pack_adc p JOIN adc a ON a.adc_id = p.adc_id
				WHERE p.pack_id = :p AND a.mint_status <> 'CONFIRMED' ORDER BY p.adc_id
				""", UUID.class).setParameter("p", packId).getResultList();
		return ids.stream().map(UUID.class::cast).toList();
	}

	/**
	 * Ends an attempt whose key is fenced on an operator's request: it becomes RELEASED and its cards that were marked
	 * SUBMITTED become FAILED, which is what lets the pack be refunded. The caller must have fenced the key first
	 * ({@code BlockchainPort.fenceMintKey}); that is what makes FAILED true.
	 */
	@Transactional
	public void release(UUID packId, int attempt) {
		em.createNativeQuery("SELECT 1 FROM pack WHERE pack_id = :p FOR UPDATE").setParameter("p", packId)
				.getResultList();
		List<?> ids = em.createNativeQuery(
				"SELECT adc_id FROM pack_mint_item WHERE pack_id = :p AND attempt = :a ORDER BY adc_id", UUID.class)
				.setParameter("p", packId).setParameter("a", attempt).getResultList();
		List<Adc> cards = ids.stream().map(id -> em.find(Adc.class, id, LockModeType.PESSIMISTIC_WRITE)).toList();
		String state = (String) em.createNativeQuery("SELECT mint_status FROM pack_mint WHERE pack_id = :p AND attempt = :a "
				+ "FOR UPDATE").setParameter("p", packId).setParameter("a", attempt).getResultList().stream()
				.findFirst().orElse(null);
		if (state == null) {
			throw new PackMintNotFoundException();
		}
		if (state.equals("RELEASED")) {
			return;
		}
		if (!state.equals("PENDING") && !state.equals("SUBMITTING")) {
			throw new PackMintConflictException("Only an attempt the chain has not accepted can be released; this one is "
					+ state);
		}
		if (state.equals("SUBMITTING")) {
			for (Adc card : cards) {
				if (card.getMintStatus() == MintStatus.SUBMITTED) {
					card.transitionMint(MintStatus.FAILED);
				}
			}
		}
		em.flush();
		setStatus(packId, attempt, "RELEASED");
	}

	/**
	 * Gives a stuck or released mint another go. An open attempt keeps its number and its key, because what happened
	 * under that key may be unknown; a failed or released one is followed by a new attempt under a new key, for the
	 * cards that are not minted.
	 *
	 * @param attempt the attempt the operator saw, which must still be the latest, so a double request retries once
	 * @return the attempt that will run
	 */
	@Transactional
	public int retry(UUID packId, int attempt, UUID userId, String reason) {
		Attempt found = lockLatest(packId, attempt);
		if (!found.sealed()) {
			throw new PackMintConflictException("The pack is no longer sealed");
		}
		int next;
		switch (found.status()) {
			case "PENDING", "SUBMITTING", "SUBMITTED" -> {
				if (!found.stuck()) {
					throw new PackMintConflictException("This attempt is not stuck");
				}
				setStatus(packId, attempt, found.status());
				next = attempt;
			}
			case "FAILED", "RELEASED" -> {
				if (found.status().equals("FAILED") && !found.stuck()) {
					throw new PackMintConflictException("This attempt is not stuck");
				}
				next = attempt + 1;
				em.createNativeQuery("INSERT INTO pack_mint (pack_id, attempt, idempotency_key) VALUES (:p, :a, :k)")
						.setParameter("p", packId).setParameter("a", next).setParameter("k", key(packId, next))
						.executeUpdate();
			}
			default -> throw new PackMintConflictException("There is nothing to retry; this attempt is " + found.status());
		}
		record(packId, attempt, "RETRY", userId, reason);
		return next;
	}

	private record Attempt(boolean sealed, String key, String status, boolean stuck) {
	}

	private Attempt lockLatest(UUID packId, int attempt) {
		List<?> pack = em.createNativeQuery("SELECT pack_status FROM pack WHERE pack_id = :p FOR UPDATE")
				.setParameter("p", packId).getResultList();
		List<?> rows = em.createNativeQuery("""
				SELECT idempotency_key, mint_status, stuck_at IS NOT NULL FROM pack_mint
				WHERE pack_id = :p AND attempt = :a FOR UPDATE
				""").setParameter("p", packId).setParameter("a", attempt).getResultList();
		if (rows.isEmpty()) {
			throw new PackMintNotFoundException();
		}
		if (!em.createNativeQuery("SELECT 1 FROM pack_mint WHERE pack_id = :p AND attempt > :a LIMIT 1")
				.setParameter("p", packId).setParameter("a", attempt).getResultList().isEmpty()) {
			throw new PackMintConflictException("A later attempt exists for this pack");
		}
		Object[] r = (Object[]) rows.get(0);
		return new Attempt(pack.contains("SEALED"), (String) r[0], (String) r[1], (Boolean) r[2]);
	}

	private void record(UUID packId, int attempt, String action, UUID userId, String reason) {
		em.createNativeQuery("""
				INSERT INTO pack_mint_operator_action (pack_id, attempt, action, user_id, reason)
				VALUES (:p, :a, :action, :u, :r)
				""").setParameter("p", packId).setParameter("a", attempt).setParameter("action", action)
				.setParameter("u", userId).setParameter("r", reason).executeUpdate();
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

	private void setStatus(UUID packId, int attempt, String status) {
		em.createNativeQuery("UPDATE pack_mint SET mint_status = :s, updated_at = now(), progressed_at = now(), stuck_at = NULL, stuck_reason = NULL WHERE pack_id = :p AND attempt = :a")
				.setParameter("s", status).setParameter("p", packId).setParameter("a", attempt).executeUpdate();
	}

	static String key(UUID packId, int attempt) {
		return attempt == 1 ? "pack-mint:" + packId : "pack-mint:" + packId + ":" + attempt;
	}
}
