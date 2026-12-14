package com.example.collectb.adc.service;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sealed packs as their holder sees them, and opening them (PK-32, PK-04). The holder is whoever currently owns all of
 * the pack's ADCs. A pack can be opened once every ADC in it is issued, which the confirmed mint does (PK-34). Internal:
 * no authorization of its own, so the caller passes the authenticated collector's id, never one from a request.
 */
@Service
public class PackOpenService {

	/** The packs whose every card the collector holds now. */
	private static final String HELD_SEALED = """
			FROM pack p
			JOIN pack_adc pa ON pa.pack_id = p.pack_id
			JOIN adc a ON a.adc_id = pa.adc_id
			LEFT JOIN ownership_record o ON o.adc_id = pa.adc_id AND o.valid_to IS NULL AND o.collector_id = :c
			WHERE p.pack_status = 'SEALED'
			  AND p.pack_id IN (SELECT x.pack_id FROM pack_adc x JOIN ownership_record y
					ON y.adc_id = x.adc_id AND y.valid_to IS NULL AND y.collector_id = :c)
			GROUP BY p.pack_id
			HAVING count(o.ownership_id) = count(*)
			""";

	private static final String OPENABLE = """
			bool_and(a.issuance_status = 'ISSUED' AND a.asset_status = 'ACTIVE' AND o.status = 'ACTIVE')
			""";

	/** A move the chain has not confirmed yet (PK-33). */
	private static final String TRANSFER_CONFIRMING = """
			EXISTS (SELECT 1 FROM pack_transfer t WHERE t.pack_id = p.pack_id AND t.chain_status <> 'CONFIRMED')
			""";

	@PersistenceContext
	private EntityManager em;

	private final SealedPackReader sealed;

	public PackOpenService(SealedPackReader sealed) {
		this.sealed = sealed;
	}

	/** Most recently acquired first. */
	@Transactional(readOnly = true)
	public Page<SealedPackSummary> sealedPacks(UUID collectorId, int page, int size) {
		List<?> rows = em.createNativeQuery("SELECT p.pack_id, p.pack_definition_id, p.brand_id, count(*), "
				+ OPENABLE + ", max(o.valid_from) AS acquired, " + TRANSFER_CONFIRMING + HELD_SEALED + " ORDER BY acquired DESC, p.pack_id")
				.setParameter("c", collectorId).setFirstResult(page * size).setMaxResults(size).getResultList();
		Number total = (Number) em.createNativeQuery("SELECT count(*) FROM (SELECT p.pack_id " + HELD_SEALED + ") held")
				.setParameter("c", collectorId).getSingleResult();
		return new PageImpl<>(rows.stream().map(Object[].class::cast)
				.map(r -> new SealedPackSummary((UUID) r[0], (UUID) r[1], (UUID) r[2], ((Number) r[3]).intValue(),
						Boolean.TRUE.equals(r[4]), instant(r[5]), Boolean.TRUE.equals(r[6])))
				.toList(), PageRequest.of(page, size), total.longValue());
	}

	/** The packs this collector opened, newest first. The cards are read by opening again. */
	@Transactional(readOnly = true)
	public Page<OpenedPackSummary> openedPacks(UUID collectorId, int page, int size) {
		List<?> rows = em.createNativeQuery("""
				SELECT p.pack_id, p.pack_definition_id, p.brand_id,
					(SELECT count(*) FROM pack_adc pa WHERE pa.pack_id = p.pack_id), p.opened_at
				FROM pack p WHERE p.pack_status = 'OPENED' AND p.opened_by_collector_id = :c
				ORDER BY p.opened_at DESC, p.pack_id
				""").setParameter("c", collectorId).setFirstResult(page * size).setMaxResults(size).getResultList();
		Number total = (Number) em.createNativeQuery(
				"SELECT count(*) FROM pack WHERE pack_status = 'OPENED' AND opened_by_collector_id = :c")
				.setParameter("c", collectorId).getSingleResult();
		return new PageImpl<>(rows.stream().map(Object[].class::cast)
				.map(r -> new OpenedPackSummary((UUID) r[0], (UUID) r[1], (UUID) r[2], ((Number) r[3]).intValue(),
						instant(r[4])))
				.toList(), PageRequest.of(page, size), total.longValue());
	}

	/**
	 * Whether the pack is this collector's to open or to see again. Reads nothing about its contents, so that asking
	 * for someone else's or a made-up pack id never reaches the seal check.
	 *
	 * @throws PackNotFoundException it is not
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void requireHolder(UUID packId, UUID collectorId) {
		Number mine = (Number) em.createNativeQuery("""
				SELECT count(*) FROM pack p WHERE p.pack_id = :p AND (
					(p.pack_status = 'OPENED' AND p.opened_by_collector_id = :c)
					OR (p.pack_status = 'SEALED'
						AND EXISTS (SELECT 1 FROM pack_adc pa WHERE pa.pack_id = p.pack_id)
						AND NOT EXISTS (SELECT 1 FROM pack_adc pa WHERE pa.pack_id = p.pack_id
							AND NOT EXISTS (SELECT 1 FROM ownership_record o
								WHERE o.adc_id = pa.adc_id AND o.valid_to IS NULL AND o.collector_id = :c))))
				""").setParameter("p", packId).setParameter("c", collectorId).getSingleResult();
		if (mine.intValue() == 0) {
			throw new PackNotFoundException();
		}
	}

	/**
	 * Opens the pack in the caller's transaction, or returns the same cards again to the collector who opened it. The
	 * order and buyer are those the pack was sold under, which the seal covers. Anything that moves a sealed pack
	 * (PK-33, PK-35) must lock the pack row first, as this does.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public OpenedPack open(UUID packId, UUID orderId, UUID buyerCollectorId, UUID collectorId) {
		// the lock makes it open once
		List<?> status = em.createNativeQuery("SELECT pack_status FROM pack WHERE pack_id = :p FOR UPDATE")
				.setParameter("p", packId).getResultList();
		requireHolder(packId, collectorId);
		if (status.contains("OPENED")) {
			// revealed already, so a repeat does not depend on the seal key still being there
			return new OpenedPack(packId, false, cards(packId));
		}
		List<PackDrawSeal.Item> items = sealed.verifiedContents(packId, orderId, buyerCollectorId);
		List<OpenedPack.Card> cards = cards(packId);
		boolean same = cards.size() == items.size() && cards.stream().allMatch(card -> items.stream()
				.anyMatch(item -> item.position() == card.position() && item.templateId().equals(card.templateId())
						&& item.serial() == card.serial()));
		if (!same) {
			throw SealedPackReader.failed(packId, PackIntegrityException.Reason.MISMATCH);
		}
		Boolean openable = (Boolean) em.createNativeQuery("SELECT " + OPENABLE + HELD_SEALED.replace(
				"WHERE p.pack_status", "WHERE p.pack_id = :p AND p.pack_status"))
				.setParameter("c", collectorId).setParameter("p", packId).getSingleResult();
		if (!Boolean.TRUE.equals(openable)) {
			throw new PackNotOpenableException();
		}
		em.createNativeQuery("""
				UPDATE pack SET pack_status = 'OPENED', opened_at = now(), opened_by_collector_id = :c,
					updated_at = now() WHERE pack_id = :p
				""").setParameter("c", collectorId).setParameter("p", packId).executeUpdate();
		return new OpenedPack(packId, true, cards);
	}

	private List<OpenedPack.Card> cards(UUID packId) {
		List<?> rows = em.createNativeQuery("""
				SELECT pa.position, a.adc_id, a.template_id, a.serial FROM pack_adc pa
				JOIN adc a ON a.adc_id = pa.adc_id WHERE pa.pack_id = :p ORDER BY pa.position
				""").setParameter("p", packId).getResultList();
		return rows.stream().map(Object[].class::cast)
				.map(r -> new OpenedPack.Card(((Number) r[0]).intValue(), (UUID) r[1], (UUID) r[2],
						((Number) r[3]).longValue()))
				.toList();
	}

	private static Instant instant(Object value) {
		if (value instanceof Instant instant) {
			return instant;
		}
		if (value instanceof OffsetDateTime time) {
			return time.toInstant();
		}
		return ((Timestamp) value).toInstant();
	}
}
