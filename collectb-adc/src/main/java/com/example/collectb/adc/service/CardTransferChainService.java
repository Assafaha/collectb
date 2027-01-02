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
 * How far each single-card transfer has come on the chain (TR-04). The ledger moved already; this only tracks the chain
 * following it. A card has at most one open transfer. Every write names the attempt it is about and does nothing when
 * the row has moved on. Internal, with no authorization of its own.
 */
@Service
public class CardTransferChainService {

	/** A transfer that the chain has not confirmed. */
	public record Head(UUID transferId, UUID adcId, UUID toCollectorId, int attempt, String status, boolean resendDue) {

		public String key() {
			return keyOf(transferId, attempt);
		}
	}

	/** Under which key the card may be sent now. */
	public record Work(String key, int attempt) {
	}

	public record StuckTransfer(UUID transferId, UUID adcId, String status) {
	}

	@PersistenceContext
	private EntityManager em;

	/** The transfers there is something to do for; a failed one appears again once its retry is due. */
	@Transactional(readOnly = true)
	public List<Head> openHeads(int limit, Duration resubmitAfter) {
		List<?> rows = em.createNativeQuery("""
				SELECT transfer_id, adc_id, to_collector_id, chain_attempt, chain_status,
					coalesce(chain_sent_at < now() - (:resend * interval '1 second'), true)
				FROM card_transfer
				WHERE chain_status <> 'CONFIRMED' AND (chain_status <> 'FAILED' OR coalesce(chain_next_at <= now(), true))
				ORDER BY chain_checked_at NULLS FIRST, created_at
				""").setParameter("resend", resubmitAfter.toSeconds()).setMaxResults(limit).getResultList();
		return rows.stream().map(Object[].class::cast)
				.map(r -> new Head((UUID) r[0], (UUID) r[1], (UUID) r[2], ((Number) r[3]).intValue(), (String) r[4],
						Boolean.TRUE.equals(r[5])))
				.toList();
	}

	/**
	 * Checks, under the card's lock, that it can move on the chain: a frozen card waits. A failed transfer whose retry
	 * is due becomes PENDING under the next attempt. Empty when nothing may be sent.
	 */
	@Transactional
	public Optional<Work> prepare(UUID transferId, int attempt) {
		List<?> card = em.createNativeQuery("""
				SELECT a.adc_id FROM adc a
				WHERE a.adc_id = (SELECT adc_id FROM card_transfer WHERE transfer_id = :t)
				  AND a.issuance_status = 'ISSUED' AND a.mint_status = 'CONFIRMED' AND a.asset_status = 'ACTIVE'
				FOR SHARE OF a
				""").setParameter("t", transferId).getResultList();
		if (card.isEmpty()) {
			return Optional.empty();
		}
		List<?> row = em.createNativeQuery("""
				SELECT chain_status FROM card_transfer
				WHERE transfer_id = :t AND chain_attempt = :a AND (chain_status IN ('PENDING', 'SUBMITTED')
					OR chain_status = 'FAILED' AND coalesce(chain_next_at <= now(), true))
				FOR NO KEY UPDATE
				""").setParameter("t", transferId).setParameter("a", attempt).getResultList();
		if (row.isEmpty()) {
			return Optional.empty();
		}
		int current = attempt;
		if (row.contains("FAILED")) {
			current++;
			em.createNativeQuery("""
					UPDATE card_transfer SET chain_status = 'PENDING', chain_attempt = :a, chain_sent_at = NULL,
						chain_next_at = NULL WHERE transfer_id = :t
					""").setParameter("t", transferId).setParameter("a", current).executeUpdate();
		}
		return Optional.of(new Work(keyOf(transferId, current), current));
	}

	/**
	 * The chain has the transfer and has not settled it. {@code sent} says it was just sent, which starts the wait for
	 * a re-send; reading how far it has come does not.
	 */
	@Transactional
	public void submitted(UUID transferId, int attempt, boolean sent) {
		em.createNativeQuery("""
				UPDATE card_transfer SET chain_status = 'SUBMITTED',
					chain_sent_at = CASE WHEN :sent THEN now() ELSE coalesce(chain_sent_at, now()) END
				WHERE transfer_id = :t AND chain_attempt = :a AND chain_status IN ('PENDING', 'SUBMITTED')
				""").setParameter("t", transferId).setParameter("a", attempt).setParameter("sent", sent).executeUpdate();
	}

	/** The chain confirmed the transfer. Not conditional on the card: what the chain did is recorded. */
	@Transactional
	public void confirmed(UUID transferId, int attempt) {
		em.createNativeQuery("""
				UPDATE card_transfer SET chain_status = 'CONFIRMED'
				WHERE transfer_id = :t AND chain_attempt = :a AND chain_status <> 'CONFIRMED'
				""").setParameter("t", transferId).setParameter("a", attempt).executeUpdate();
	}

	/** The attempt failed for good. The same transfer is tried again later, under a new key, without end. */
	@Transactional
	public void failed(UUID transferId, int attempt) {
		em.createNativeQuery("""
				UPDATE card_transfer SET chain_status = 'FAILED', chain_next_at = now() + (:wait * interval '1 second')
				WHERE transfer_id = :t AND chain_attempt = :a AND chain_status IN ('PENDING', 'SUBMITTED')
				""").setParameter("t", transferId).setParameter("a", attempt)
				.setParameter("wait", PackTransferChainService.backoff(attempt).toSeconds()).executeUpdate();
	}

	/** Moves the transfer to the back of the queue, so one that waits does not keep others from being looked at. */
	@Transactional
	public void touch(UUID transferId) {
		em.createNativeQuery("UPDATE card_transfer SET chain_checked_at = now() WHERE transfer_id = :t")
				.setParameter("t", transferId).executeUpdate();
	}

	/** Flags the transfers that have not been confirmed within {@code after}, and returns those flagged by this call. */
	@Transactional
	public List<StuckTransfer> markStuck(Duration after) {
		List<?> rows = em.createNativeQuery("""
				UPDATE card_transfer SET stuck_at = now()
				WHERE stuck_at IS NULL AND chain_status <> 'CONFIRMED'
				  AND created_at < now() - (:s * interval '1 second')
				RETURNING transfer_id, adc_id, chain_status
				""").setParameter("s", after.toSeconds()).getResultList();
		return rows.stream().map(Object[].class::cast)
				.map(r -> new StuckTransfer((UUID) r[0], (UUID) r[1], (String) r[2])).toList();
	}

	private static String keyOf(UUID transferId, int attempt) {
		return "card-transfer:" + transferId + ":" + attempt;
	}
}
