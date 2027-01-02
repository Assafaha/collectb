package com.example.collectb.adc.service;

import java.util.Collection;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

/**
 * Serial allocation for issuance (decision D-01). Limited editions up to {@code collectb.adc.edition.pool-max-size}
 * use a pre-allocated pool in {@code edition_serial}; larger and open editions use the atomic counter in
 * {@code edition_counter} (never reused, so they may have gaps).
 *
 * <p>The issuing transaction does: {@link #claimHighest} the serial, insert the {@code Adc} with it, then {@link #attach}.
 * All of that is local database work; no external call (custody, chain) may happen inside that transaction, because
 * the claimed row stays locked until it ends. Afterwards, once the outcome is known: {@link #confirm} when the ADC
 * is issued (the serial is never reused), {@link #release} when it is cancelled (the serial returns to the pool).
 * A failed issuance that is retried simply keeps its serial.
 *
 * <p>Concurrency: pool rows are claimed with {@code FOR UPDATE SKIP LOCKED}, so claimers never wait for each other;
 * a claimer may briefly report sold-out while the last free serials are held by transactions that may still roll
 * back, and a retry then succeeds. The counter is a single atomic {@code UPDATE ... RETURNING}.
 */
@Service
public class EditionAllocationService {

	@PersistenceContext
	private EntityManager em;

	private final int poolMaxSize;

	public EditionAllocationService(
			@Value("${collectb.adc.edition.pool-max-size:100000}") int poolMaxSize) {
		this.poolMaxSize = poolMaxSize;
	}

	/**
	 * Prepares serials for a template whose edition size is now fixed (called when it is approved). Idempotent:
	 * does nothing if the template already has a pool or a counter, so it never resets reserved serials.
	 */
	@Transactional
	public void provisionEdition(UUID templateId, long editionSize) {
		if (editionSize <= 0) {
			throw new IllegalArgumentException("editionSize must be positive");
		}
		if (isProvisioned(templateId)) {
			return;
		}
		if (editionSize <= poolMaxSize) {
			em.createNativeQuery("""
					INSERT INTO edition_serial (template_id, serial)
					SELECT :t, g FROM generate_series(1, :n) AS g
					ON CONFLICT DO NOTHING
					""").setParameter("t", templateId).setParameter("n", editionSize).executeUpdate();
		}
		else {
			provisionCounter(templateId, editionSize);
		}
	}

	/** Creates the counter for a template; {@code maxSerial} null means an open (unlimited) edition. Idempotent. */
	@Transactional
	public void provisionCounter(UUID templateId, Long maxSerial) {
		em.createNativeQuery("""
				INSERT INTO edition_counter (template_id, max_serial) VALUES (:t, :m)
				ON CONFLICT DO NOTHING
				""").setParameter("t", templateId).setParameter("m", maxSerial).executeUpdate();
	}

	/**
	 * Takes the highest free serial, for a card issued directly (A-12). Packs take the lowest ({@link #tryClaim}): with
	 * one order for both, a brand could tell from a gap in the serials it gets what a sealed pack drew (PK-04). For a pool
	 * the row stays locked (still FREE) until the caller attaches it to an ADC in the same transaction; for a counter the
	 * serial is consumed immediately.
	 *
	 * @throws EditionSoldOutException no serial is left
	 * @throws EditionNotProvisionedException the template has no serials, or an open edition, which has no highest one
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public long claimHighest(UUID templateId) {
		List<?> serials = em.createNativeQuery("""
				SELECT serial FROM edition_serial
				WHERE template_id = :t AND status = 'FREE'
				ORDER BY serial DESC LIMIT 1 FOR UPDATE SKIP LOCKED
				""").setParameter("t", templateId).getResultList();
		if (serials.isEmpty()) {
			serials = em.createNativeQuery("""
					UPDATE edition_counter SET taken_from_top = taken_from_top + 1, updated_at = now()
					WHERE template_id = :t AND next_serial <= max_serial - taken_from_top
					RETURNING max_serial - taken_from_top + 1
					""").setParameter("t", templateId).getResultList();
		}
		if (!serials.isEmpty()) {
			return ((Number) serials.get(0)).longValue();
		}
		if (isProvisioned(templateId) && !isOpen(templateId)) {
			throw new EditionSoldOutException(templateId);
		}
		throw new EditionNotProvisionedException(templateId);
	}

	/**
	 * Takes the lowest free serial, for a pack; empty if there is none, so the caller can try another template without its
	 * transaction being marked for rollback. Locks as {@link #claimHighest}.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public OptionalLong tryClaim(UUID templateId) {
		List<?> free = em.createNativeQuery("""
				SELECT serial FROM edition_serial
				WHERE template_id = :t AND status = 'FREE'
				ORDER BY serial LIMIT 1 FOR UPDATE SKIP LOCKED
				""").setParameter("t", templateId).getResultList();
		if (!free.isEmpty()) {
			return OptionalLong.of(((Number) free.get(0)).longValue());
		}
		List<?> counted = em.createNativeQuery("""
				UPDATE edition_counter SET next_serial = next_serial + 1, updated_at = now()
				WHERE template_id = :t AND (max_serial IS NULL OR next_serial <= max_serial - taken_from_top)
				RETURNING next_serial - 1
				""").setParameter("t", templateId).getResultList();
		if (!counted.isEmpty()) {
			return OptionalLong.of(((Number) counted.get(0)).longValue());
		}
		return OptionalLong.empty();
	}

	/**
	 * Locks the counters of these templates in id order. A caller that takes several serials does this first, so two
	 * such callers cannot deadlock on counter rows. Pool rows never wait (SKIP LOCKED).
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void lockCounters(Collection<UUID> templateIds) {
		if (templateIds.isEmpty()) {
			return;
		}
		em.createNativeQuery("""
				SELECT template_id FROM edition_counter WHERE template_id IN (:ids)
				ORDER BY template_id FOR UPDATE
				""", UUID.class).setParameter("ids", templateIds).getResultList();
	}

	/** Reserves a claimed pool serial for a held pack, before any ADC exists. No-op for counter editions. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void reserveForPack(UUID templateId, long serial, UUID packId) {
		int updated = em.createNativeQuery("""
				UPDATE edition_serial SET status = 'RESERVED', pack_id = :p, updated_at = now()
				WHERE template_id = :t AND serial = :s AND status = 'FREE'
				""").setParameter("p", packId).setParameter("t", templateId).setParameter("s", serial).executeUpdate();
		if (updated == 0 && !counterExists(templateId)) {
			// no template or serial in the message: pack contents are hidden
			throw new IllegalStateException("A claimed serial is no longer free");
		}
	}

	/**
	 * Returns the pool serials a pack holds and no ADC has taken. Counter editions never get a number back, so their
	 * capacity shrinks (D-01 allows gaps).
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void releasePack(UUID packId) {
		em.createNativeQuery("""
				UPDATE edition_serial SET status = 'FREE', pack_id = NULL, updated_at = now()
				WHERE pack_id = :p AND status = 'RESERVED' AND adc_id IS NULL
				""").setParameter("p", packId).executeUpdate();
	}

	/** Reserves a claimed pool serial for the ADC (the ADC row must already be flushed). No-op for counter editions. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void attach(UUID templateId, long serial, UUID adcId) {
		int updated = em.createNativeQuery("""
				UPDATE edition_serial SET status = 'RESERVED', adc_id = :a, updated_at = now()
				WHERE template_id = :t AND serial = :s AND status = 'FREE'
				""").setParameter("a", adcId).setParameter("t", templateId).setParameter("s", serial).executeUpdate();
		if (updated == 0 && !counterExists(templateId)) {
			throw new IllegalStateException("Serial " + serial + " of template " + templateId + " is not free");
		}
	}

	/**
	 * Gives a serial that a pack reserved to the ADC made from it. Counter editions have no row; their serial only has to
	 * have been handed out.
	 *
	 * @throws PackFillException the serial is not the pack's; no template or serial is named
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void attachFromPack(UUID templateId, long serial, UUID packId, UUID adcId) {
		int updated = em.createNativeQuery("""
				UPDATE edition_serial SET adc_id = :a, updated_at = now()
				WHERE template_id = :t AND serial = :s AND pack_id = :p AND status = 'RESERVED' AND adc_id IS NULL
				""").setParameter("a", adcId).setParameter("t", templateId).setParameter("s", serial)
				.setParameter("p", packId).executeUpdate();
		if (updated == 1) {
			return;
		}
		boolean handedOut = !em.createNativeQuery(
				"SELECT 1 FROM edition_counter WHERE template_id = :t AND next_serial > :s")
				.setParameter("t", templateId).setParameter("s", serial).getResultList().isEmpty();
		if (!handedOut) {
			throw new PackFillException(packId, PackFillException.Reason.SERIAL_NOT_RESERVED);
		}
	}

	/** The ADC was issued: its pool serial is permanently taken and never reused. No-op for counter editions. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void confirm(UUID adcId) {
		em.createNativeQuery("""
				UPDATE edition_serial SET status = 'CONFIRMED', updated_at = now()
				WHERE adc_id = :a AND status = 'RESERVED'
				""").setParameter("a", adcId).executeUpdate();
	}

	/** The ADC was cancelled: its pool serial goes back to the pool. Confirmed serials are untouched. No-op for counter editions. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void release(UUID adcId) {
		em.createNativeQuery("""
				UPDATE edition_serial SET status = 'FREE', adc_id = NULL, pack_id = NULL, updated_at = now()
				WHERE adc_id = :a AND status = 'RESERVED'
				""").setParameter("a", adcId).executeUpdate();
	}

	/** The ADC was voided after its mint was submitted: a token may exist, so the serial is never used again. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void retire(UUID adcId) {
		em.createNativeQuery("""
				UPDATE edition_serial SET status = 'RETIRED', updated_at = now()
				WHERE adc_id = :a AND status IN ('RESERVED', 'CONFIRMED')
				""").setParameter("a", adcId).executeUpdate();
	}

	/** Which of these templates could still give out at least one serial now. Held serials do not count. */
	@Transactional(readOnly = true)
	public Set<UUID> templatesWithFreeSerial(Collection<UUID> templateIds) {
		if (templateIds.isEmpty()) {
			return Set.of();
		}
		List<?> ids = em.createNativeQuery("""
				SELECT template_id FROM edition_serial WHERE template_id IN (:ids) AND status = 'FREE'
				UNION
				SELECT template_id FROM edition_counter
				WHERE template_id IN (:ids) AND (max_serial IS NULL OR next_serial <= max_serial - taken_from_top)
				""", UUID.class).setParameter("ids", templateIds).getResultList();
		return ids.stream().map(UUID.class::cast).collect(Collectors.toSet());
	}

	private boolean isProvisioned(UUID templateId) {
		return counterExists(templateId) || !em.createNativeQuery("SELECT 1 FROM edition_serial WHERE template_id = :t LIMIT 1")
				.setParameter("t", templateId).getResultList().isEmpty();
	}

	private boolean isOpen(UUID templateId) {
		return !em.createNativeQuery("SELECT 1 FROM edition_counter WHERE template_id = :t AND max_serial IS NULL")
				.setParameter("t", templateId).getResultList().isEmpty();
	}

	private boolean counterExists(UUID templateId) {
		return !em.createNativeQuery("SELECT 1 FROM edition_counter WHERE template_id = :t")
				.setParameter("t", templateId).getResultList().isEmpty();
	}
}
