package com.example.collectb.adc.service;

import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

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

	public PackHoldService(EditionAllocationService editions, PackDraw draw) {
		this.editions = editions;
		this.draw = draw;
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
		List<List<UUID>> candidates = draw.rank(slots).candidates();
		int position = 1;
		for (int i = 0; i < slots.size(); i++) {
			PackDraw.DrawSlot slot = slots.get(i);
			int taken = 0;
			for (UUID templateId : candidates.get(i)) {
				if (taken == slot.count()) {
					break;
				}
				OptionalLong serial = editions.tryClaim(templateId);
				if (serial.isPresent()) {
					editions.reserveForPack(templateId, serial.getAsLong(), packId);
					addItem(packId, position++, slot.packSlotId(), templateId, serial.getAsLong());
					taken++;
				}
			}
			if (taken < slot.count()) {
				throw new PackSlotUnfillableException();
			}
		}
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

	private void addItem(UUID packId, int position, UUID slotId, UUID templateId, long serial) {
		em.createNativeQuery("""
				INSERT INTO pack_slot_item (pack_id, position, pack_slot_id, template_id, serial)
				VALUES (:p, :o, :s, :t, :n)
				""").setParameter("p", packId).setParameter("o", position).setParameter("s", slotId)
				.setParameter("t", templateId).setParameter("n", serial).executeUpdate();
	}
}
