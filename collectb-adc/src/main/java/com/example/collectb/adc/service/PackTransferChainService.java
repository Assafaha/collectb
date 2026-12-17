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
 * How far each sealed-pack transfer has come on the chain (PK-34b). The ledger moved when the collector made the
 * transfer; this only tracks the chain following it. Of a pack's transfers only the head is ever worked on: the lowest
 * {@code sequence_no} that is not CONFIRMED, so a later transfer waits for an earlier one, also while that one failed
 * and waits for its retry. Every write names the attempt it is about and does nothing when the row has moved on.
 * Internal, with no authorization of its own.
 */
@Service
public class PackTransferChainService {

	private static final Duration FIRST_RETRY = Duration.ofMinutes(1);
	private static final Duration LONGEST_RETRY = Duration.ofHours(1);

	/** The transfer of a pack that is next for the chain. */
	public record Head(UUID transferId, UUID packId, UUID toCollectorId, int attempt, String status,
			boolean resendDue) {

		public String key() {
			return keyOf(transferId, attempt);
		}
	}

	/** What may be sent now, under which key. */
	public record Work(String key, int attempt, List<UUID> adcIds) {
	}

	public record StuckTransfer(UUID transferId, UUID packId, String status) {
	}

	@PersistenceContext
	private EntityManager em;

	/** The heads there is something to do for; a failed head appears again once its retry is due. */
	@Transactional(readOnly = true)
	public List<Head> openHeads(int limit, Duration resubmitAfter) {
		// the head is chosen first and filtered second: filtering first would put the next transfer in its place
		List<?> rows = em.createNativeQuery("""
				SELECT h.transfer_id, h.pack_id, h.to_collector_id, h.chain_attempt, h.chain_status,
					coalesce(h.chain_sent_at < now() - (:resend * interval '1 second'), true)
				FROM (SELECT DISTINCT ON (pack_id) * FROM pack_transfer
					WHERE chain_status <> 'CONFIRMED' ORDER BY pack_id, sequence_no) h
				WHERE h.chain_status <> 'FAILED' OR coalesce(h.chain_next_at <= now(), true)
				ORDER BY h.chain_checked_at NULLS FIRST, h.created_at
				""").setParameter("resend", resubmitAfter.toSeconds()).setMaxResults(limit).getResultList();
		return rows.stream().map(Object[].class::cast)
				.map(r -> new Head((UUID) r[0], (UUID) r[1], (UUID) r[2], ((Number) r[3]).intValue(), (String) r[4],
						Boolean.TRUE.equals(r[5])))
				.toList();
	}

	/**
	 * Checks, under the pack's and its cards' locks, that this transfer is still the head and its cards can move on the
	 * chain. A failed head whose retry is due becomes PENDING under the next attempt. Empty when nothing may be sent.
	 */
	@Transactional
	public Optional<Work> prepare(UUID transferId, int attempt) {
		List<?> pack = em.createNativeQuery("""
				SELECT p.pack_id, p.pack_status FROM pack p
				WHERE p.pack_id = (SELECT pack_id FROM pack_transfer WHERE transfer_id = :t) FOR UPDATE
				""").setParameter("t", transferId).getResultList();
		if (pack.isEmpty()) {
			return Optional.empty();
		}
		UUID packId = (UUID) ((Object[]) pack.get(0))[0];
		if (!List.of("SEALED", "OPENED").contains(((Object[]) pack.get(0))[1])) {
			return Optional.empty();
		}
		List<?> cards = em.createNativeQuery("""
				SELECT a.adc_id, (a.issuance_status = 'ISSUED' AND a.mint_status = 'CONFIRMED' AND a.asset_status = 'ACTIVE')
				FROM pack_adc pa JOIN adc a ON a.adc_id = pa.adc_id
				WHERE pa.pack_id = :p ORDER BY a.adc_id FOR SHARE OF a
				""").setParameter("p", packId).getResultList();
		if (cards.isEmpty() || !cards.stream().allMatch(card -> Boolean.TRUE.equals(((Object[]) card)[1]))) {
			return Optional.empty();
		}
		List<?> row = em.createNativeQuery("""
				SELECT t.chain_status, coalesce(t.chain_next_at <= now(), true)
				FROM pack_transfer t
				WHERE t.transfer_id = :t AND t.chain_attempt = :a AND t.chain_status <> 'CONFIRMED'
				  AND NOT EXISTS (SELECT 1 FROM pack_transfer e WHERE e.pack_id = t.pack_id
					AND e.sequence_no < t.sequence_no AND e.chain_status <> 'CONFIRMED')
				FOR NO KEY UPDATE OF t
				""").setParameter("t", transferId).setParameter("a", attempt).getResultList();
		if (row.isEmpty()) {
			return Optional.empty();
		}
		int current = attempt;
		if ("FAILED".equals(((Object[]) row.get(0))[0])) {
			if (!Boolean.TRUE.equals(((Object[]) row.get(0))[1])) {
				return Optional.empty();
			}
			current++;
			em.createNativeQuery("""
					UPDATE pack_transfer SET chain_status = 'PENDING', chain_attempt = :a, chain_sent_at = NULL,
						chain_next_at = NULL WHERE transfer_id = :t
					""").setParameter("t", transferId).setParameter("a", current).executeUpdate();
		}
		return Optional.of(new Work(keyOf(transferId, current), current,
				cards.stream().map(card -> (UUID) ((Object[]) card)[0]).toList()));
	}

	/**
	 * The chain has the transfer and has not settled it. {@code sent} says it was just sent, which starts the wait for
	 * a re-send; reading how far it has come does not.
	 */
	@Transactional
	public void submitted(UUID transferId, int attempt, boolean sent) {
		lockPackAndCards(transferId);
		em.createNativeQuery("""
				UPDATE pack_transfer SET chain_status = 'SUBMITTED',
					chain_sent_at = CASE WHEN :sent THEN now() ELSE coalesce(chain_sent_at, now()) END
				WHERE transfer_id = :t AND chain_attempt = :a AND chain_status IN ('PENDING', 'SUBMITTED')
				""").setParameter("t", transferId).setParameter("a", attempt).setParameter("sent", sent).executeUpdate();
	}

	/** The chain confirmed the transfer. Not conditional on the cards: what the chain did is recorded. */
	@Transactional
	public void confirmed(UUID transferId, int attempt) {
		lockPackAndCards(transferId);
		int updated = em.createNativeQuery("""
				UPDATE pack_transfer SET chain_status = 'CONFIRMED'
				WHERE transfer_id = :t AND chain_attempt = :a AND chain_status <> 'CONFIRMED'
				""").setParameter("t", transferId).setParameter("a", attempt).executeUpdate();
		if (updated == 1) {
			// the next transfer of the pack is due from now, which is what its stuck clock counts from
			em.createNativeQuery("""
					UPDATE pack_transfer n SET chain_progressed_at = now()
					FROM pack_transfer t
					WHERE t.transfer_id = :t AND n.pack_id = t.pack_id AND n.sequence_no = t.sequence_no + 1
					""").setParameter("t", transferId).executeUpdate();
		}
	}

	/** The attempt failed for good. The same transfer is tried again later, under a new key, without end. */
	@Transactional
	public void failed(UUID transferId, int attempt) {
		lockPackAndCards(transferId);
		em.createNativeQuery("""
				UPDATE pack_transfer SET chain_status = 'FAILED', chain_next_at = now() + (:wait * interval '1 second')
				WHERE transfer_id = :t AND chain_attempt = :a AND chain_status IN ('PENDING', 'SUBMITTED')
				""").setParameter("t", transferId).setParameter("a", attempt)
				.setParameter("wait", backoff(attempt).toSeconds()).executeUpdate();
	}

	/** Moves the transfer to the back of the queue, so one that waits does not keep others from being looked at. */
	@Transactional
	public void touch(UUID transferId) {
		em.createNativeQuery("UPDATE pack_transfer SET chain_checked_at = now() WHERE transfer_id = :t")
				.setParameter("t", transferId).executeUpdate();
	}

	/** Flags the heads that have not been confirmed within {@code after}, and returns those flagged by this call. */
	@Transactional
	public List<StuckTransfer> markStuck(Duration after) {
		List<?> rows = em.createNativeQuery("""
				UPDATE pack_transfer s SET stuck_at = now()
				WHERE s.stuck_at IS NULL AND s.transfer_id IN (
					SELECT h.transfer_id FROM (SELECT DISTINCT ON (pack_id) * FROM pack_transfer
						WHERE chain_status <> 'CONFIRMED' ORDER BY pack_id, sequence_no) h
					WHERE coalesce(h.chain_progressed_at, h.created_at) < now() - (:s * interval '1 second'))
				RETURNING s.transfer_id, s.pack_id, s.chain_status
				""").setParameter("s", after.toSeconds()).getResultList();
		return rows.stream().map(Object[].class::cast)
				.map(r -> new StuckTransfer((UUID) r[0], (UUID) r[1], (String) r[2])).toList();
	}

	static Duration backoff(int attempt) {
		Duration wait = FIRST_RETRY.multipliedBy(1L << Math.min(attempt - 1, 10));
		return wait.compareTo(LONGEST_RETRY) > 0 ? LONGEST_RETRY : wait;
	}

	private static String keyOf(UUID transferId, int attempt) {
		return "pack-transfer:" + transferId + ":" + attempt;
	}

	/** The lock order of everything that touches a pack: the pack, then its cards by id. */
	private void lockPackAndCards(UUID transferId) {
		em.createNativeQuery("""
				SELECT 1 FROM pack WHERE pack_id = (SELECT pack_id FROM pack_transfer WHERE transfer_id = :t) FOR UPDATE
				""").setParameter("t", transferId).getResultList();
		em.createNativeQuery("""
				SELECT 1 FROM pack_adc pa JOIN adc a ON a.adc_id = pa.adc_id
				WHERE pa.pack_id = (SELECT pack_id FROM pack_transfer WHERE transfer_id = :t)
				ORDER BY a.adc_id FOR SHARE OF a
				""").setParameter("t", transferId).getResultList();
	}
}
