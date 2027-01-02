package com.example.collectb.adc.service;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * How far the burn of each refunded pack's tokens has come (PK-34c). The ledger voided the pack at the refund; this only
 * tracks the chain following it. A voided pack never changes again, so every write locks its {@code pack_void} row alone
 * and names the attempt it is about, doing nothing when the row has moved on. Internal, with no authorization of its
 * own.
 */
@Service
public class PackBurnChainService {

	/** A refunded pack whose tokens there is something to do for. */
	public record Head(UUID packId, int attempt, String status, boolean resendDue) {

		public String key() {
			return keyOf(packId, attempt);
		}
	}

	/** What may be sent now, under which key. */
	public record Work(String key, int attempt, List<UUID> adcIds) {
	}

	public record StuckBurn(UUID packId, String status) {
	}

	@PersistenceContext
	private EntityManager em;

	/** The open burns; a failed one appears again once its retry is due. */
	@Transactional(readOnly = true)
	public List<Head> openHeads(int limit, Duration resubmitAfter) {
		List<?> rows = em.createNativeQuery("""
				SELECT pack_id, chain_attempt, chain_status,
					coalesce(chain_sent_at < now() - (:resend * interval '1 second'), true)
				FROM pack_void
				WHERE chain_status IN ('PENDING', 'SUBMITTED')
					OR chain_status = 'FAILED' AND coalesce(chain_next_at <= now(), true)
				ORDER BY chain_checked_at NULLS FIRST, created_at
				""").setParameter("resend", resubmitAfter.toSeconds()).setMaxResults(limit).getResultList();
		return rows.stream().map(Object[].class::cast)
				.map(r -> new Head((UUID) r[0], ((Number) r[1]).intValue(), (String) r[2], Boolean.TRUE.equals(r[3])))
				.toList();
	}

	/**
	 * What to burn for this attempt: the cards of the pack that have a token. A failed burn whose retry is due becomes
	 * PENDING under the next attempt. Empty when nothing may be sent.
	 */
	@Transactional
	public Optional<Work> prepare(UUID packId, int attempt) {
		List<?> row = em.createNativeQuery("""
				SELECT chain_status, coalesce(chain_next_at <= now(), true) FROM pack_void
				WHERE pack_id = :p AND chain_attempt = :a AND chain_status IN ('PENDING', 'SUBMITTED', 'FAILED')
				FOR NO KEY UPDATE
				""").setParameter("p", packId).setParameter("a", attempt).getResultList();
		if (row.isEmpty()) {
			return Optional.empty();
		}
		List<UUID> adcIds = em.createNativeQuery("""
				SELECT a.adc_id FROM pack_adc pa JOIN adc a ON a.adc_id = pa.adc_id
				WHERE pa.pack_id = :p AND a.mint_status = 'CONFIRMED' ORDER BY a.adc_id
				""").setParameter("p", packId).getResultList().stream().map(UUID.class::cast).toList();
		if (adcIds.isEmpty()) {
			return Optional.empty();
		}
		int current = attempt;
		if ("FAILED".equals(((Object[]) row.get(0))[0])) {
			if (!Boolean.TRUE.equals(((Object[]) row.get(0))[1])) {
				return Optional.empty();
			}
			current++;
			em.createNativeQuery("""
					UPDATE pack_void SET chain_status = 'PENDING', chain_attempt = :a, chain_sent_at = NULL,
						chain_next_at = NULL WHERE pack_id = :p
					""").setParameter("p", packId).setParameter("a", current).executeUpdate();
		}
		return Optional.of(new Work(keyOf(packId, current), current, adcIds));
	}

	/**
	 * The chain has the burn and has not settled it. {@code sent} says it was just sent, which starts the wait for a
	 * re-send; reading how far it has come does not.
	 */
	@Transactional
	public void submitted(UUID packId, int attempt, boolean sent) {
		em.createNativeQuery("""
				UPDATE pack_void SET chain_status = 'SUBMITTED',
					chain_sent_at = CASE WHEN :sent THEN now() ELSE coalesce(chain_sent_at, now()) END
				WHERE pack_id = :p AND chain_attempt = :a AND chain_status IN ('PENDING', 'SUBMITTED')
				""").setParameter("p", packId).setParameter("a", attempt).setParameter("sent", sent).executeUpdate();
	}

	@Transactional
	public void confirmed(UUID packId, int attempt) {
		em.createNativeQuery("""
				UPDATE pack_void SET chain_status = 'CONFIRMED'
				WHERE pack_id = :p AND chain_attempt = :a AND chain_status IN ('PENDING', 'SUBMITTED', 'FAILED')
				""").setParameter("p", packId).setParameter("a", attempt).executeUpdate();
	}

	/** The attempt failed for good: nothing was burned. It is tried again later, under a new key, without end. */
	@Transactional
	public void failed(UUID packId, int attempt) {
		em.createNativeQuery("""
				UPDATE pack_void SET chain_status = 'FAILED', chain_next_at = now() + (:wait * interval '1 second')
				WHERE pack_id = :p AND chain_attempt = :a AND chain_status IN ('PENDING', 'SUBMITTED')
				""").setParameter("p", packId).setParameter("a", attempt)
				.setParameter("wait", PackTransferChainService.backoff(attempt).toSeconds()).executeUpdate();
	}

	/** Moves the burn to the back of the queue, so one that waits does not keep others from being looked at. */
	@Transactional
	public void touch(UUID packId) {
		em.createNativeQuery("UPDATE pack_void SET chain_checked_at = now() WHERE pack_id = :p")
				.setParameter("p", packId).executeUpdate();
	}

	/** Flags the burns not confirmed within {@code after} of the refund, and returns those flagged by this call. */
	@Transactional
	public List<StuckBurn> markStuck(Duration after) {
		List<?> rows = em.createNativeQuery("""
				UPDATE pack_void SET stuck_at = now()
				WHERE stuck_at IS NULL AND chain_status IN ('PENDING', 'SUBMITTED', 'FAILED')
					AND created_at < now() - (:s * interval '1 second')
				RETURNING pack_id, chain_status
				""").setParameter("s", after.toSeconds()).getResultList();
		return rows.stream().map(Object[].class::cast).map(r -> new StuckBurn((UUID) r[0], (String) r[1])).toList();
	}

	private static String keyOf(UUID packId, int attempt) {
		return "pack-burn:" + packId + ":" + attempt;
	}
}
