package com.example.collectb.adc.service;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.json.JsonMapper;

/**
 * Reserves the contents of a pack and gives them back (decisions PK-03, PK-04). Internal, with no authorization of its
 * own. What a pack holds never leaves this module: callers only get the pack id, and nothing here is logged.
 * Both operations run in the caller's transaction.
 */
@Service
public class PackHoldService {

	@PersistenceContext
	private EntityManager em;

	private final EditionAllocationService editions;
	private final PackDraw draw;
	private final JsonMapper json;

	public PackHoldService(EditionAllocationService editions, PackDraw draw, JsonMapper json) {
		this.editions = editions;
		this.draw = draw;
		this.json = json;
	}

	/**
	 * Creates a HELD pack with a reserved serial for every card, all or nothing.
	 *
	 * @throws PackSlotUnfillableException a slot has too few templates with a serial; the transaction must roll back
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public UUID hold(UUID packDefinitionId, UUID brandId, List<PackDraw.DrawSlot> slots) {
		editions.lockCounters(slots.stream().flatMap(slot -> slot.templateIds().stream()).toList());
		UUID packId = UUID.randomUUID();
		em.createNativeQuery("""
				INSERT INTO pack (pack_id, pack_definition_id, brand_id, pack_status)
				VALUES (:p, :d, :b, 'HELD')
				""").setParameter("p", packId).setParameter("d", packDefinitionId).setParameter("b", brandId)
				.executeUpdate();
		PackDraw.Ranking ranking = draw.rank(slots);
		List<UUID> skipped = new ArrayList<>();
		List<PackSelection.Pick> picks = PackSelection.select(slots, ranking.candidates(), templateId -> {
			OptionalLong serial = editions.tryClaim(templateId);
			if (serial.isEmpty()) {
				skipped.add(templateId);
			}
			return serial;
		});
		int position = 1;
		for (PackSelection.Pick pick : picks) {
			editions.reserveForPack(pick.templateId(), pick.serial(), packId);
			addItem(packId, position++, pick.packSlotId(), pick.templateId(), pick.serial());
		}
		recordDraw(packId, ranking, slots, skipped);
		return packId;
	}

	/** Gives back what a held pack reserved. Repeating it does nothing; a pack that moved on cannot be released. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void release(UUID packId) {
		int released = em.createNativeQuery("""
				UPDATE pack SET pack_status = 'RELEASED', updated_at = now()
				WHERE pack_id = :p AND pack_status = 'HELD'
				""").setParameter("p", packId).executeUpdate();
		if (released == 0) {
			Object status = em.createNativeQuery("SELECT pack_status FROM pack WHERE pack_id = :p")
					.setParameter("p", packId).getSingleResult();
			if (!"RELEASED".equals(status)) {
				throw new IllegalStateException("Pack " + packId + " is not held");
			}
			return;
		}
		editions.releasePack(packId);
	}

	/**
	 * What is needed to reproduce the draw in a dispute: with the items, it reveals the pack's contents. Written once;
	 * nothing in the application reads it (PK-04 leaves that to an audited break-glass role, not built yet).
	 */
	private void recordDraw(UUID packId, PackDraw.Ranking ranking, List<PackDraw.DrawSlot> slots, List<UUID> skipped) {
		em.createNativeQuery("""
				INSERT INTO pack_draw (pack_id, algorithm, seed, input, skipped)
				VALUES (:p, :a, :s, CAST(:i AS jsonb), CAST(:k AS jsonb))
				""").setParameter("p", packId).setParameter("a", ranking.algorithm()).setParameter("s", ranking.seed())
				.setParameter("i", json.writeValueAsString(slots))
				.setParameter("k", json.writeValueAsString(skipped)).executeUpdate();
	}

	private void addItem(UUID packId, int position, UUID slotId, UUID templateId, long serial) {
		em.createNativeQuery("""
				INSERT INTO pack_slot_item (pack_id, position, pack_slot_id, template_id, serial)
				VALUES (:p, :o, :s, :t, :n)
				""").setParameter("p", packId).setParameter("o", position).setParameter("s", slotId)
				.setParameter("t", templateId).setParameter("n", serial).executeUpdate();
	}
}
