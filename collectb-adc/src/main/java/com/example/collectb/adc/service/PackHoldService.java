package com.example.collectb.adc.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
	private final PackDrawSeal seal;
	private final SealedPackReader sealed;

	public PackHoldService(EditionAllocationService editions, PackDraw draw, JsonMapper json, PackDrawSeal seal,
			SealedPackReader sealed) {
		this.editions = editions;
		this.draw = draw;
		this.json = json;
		this.seal = seal;
		this.sealed = sealed;
	}

	/**
	 * Creates a HELD pack with a reserved serial for every card, all or nothing.
	 *
	 * @throws PackSlotUnfillableException a rarity ran out of templates with a serial; the transaction must roll back
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public UUID hold(UUID orderId, UUID buyerCollectorId, UUID packDefinitionId, UUID brandId,
			List<PackDraw.DrawSlot> slots, Map<UUID, List<UUID>> pools) {
		PackDraw.Input input = PackDraw.Input.canonical(slots, pools);
		editions.lockCounters(input.pools().values().stream().flatMap(List::stream).toList());
		UUID packId = UUID.randomUUID();
		em.createNativeQuery("""
				INSERT INTO pack (pack_id, pack_definition_id, brand_id, pack_status)
				VALUES (:p, :d, :b, 'HELD')
				""").setParameter("p", packId).setParameter("d", packDefinitionId).setParameter("b", brandId)
				.executeUpdate();
		PackDraw.Result result = draw.draw(input, editions::tryClaim);
		List<PackDrawSeal.Item> items = new ArrayList<>();
		for (PackDraw.Pick pick : result.picks()) {
			editions.reserveForPack(pick.templateId(), pick.serial(), packId);
			PackDrawSeal.Item item = new PackDrawSeal.Item(items.size() + 1, pick.packSlotId(), pick.templateId(),
					pick.serial());
			addItem(packId, item);
			items.add(item);
		}
		String serialized = json.writeValueAsString(input);
		// sealed from what was drawn, never from rows read back
		recordDraw(packId, serialized, result, seal.seal(new PackDrawSeal.Contents(packId, packDefinitionId, brandId,
				orderId, buyerCollectorId, result.algorithm(), result.seed(), serialized, result.skipped(), items)));
		// fails the hold, rather than selling a pack that could never be opened, if the rows do not read back as sealed
		sealed.verifiedContents(packId, orderId, buyerCollectorId);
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
	 * only the seal check reads it
	 * (PK-04 leaves people to an audited break-glass role, not built yet).
	 */
	private void recordDraw(UUID packId, String serialized, PackDraw.Result result, PackDrawSeal.Tag tag) {
		byte[] digest = sha256(serialized);
		em.createNativeQuery("""
				INSERT INTO pack_draw_input (input_digest, input) VALUES (:g, :i)
				ON CONFLICT DO NOTHING
				""").setParameter("g", digest).setParameter("i", serialized).executeUpdate();
		em.createNativeQuery("""
				INSERT INTO pack_draw (pack_id, algorithm, seed, input_digest, skipped, mac_key_id, mac)
				VALUES (:p, :a, :s, :g, CAST(:k AS jsonb), :i, :m)
				""").setParameter("p", packId).setParameter("a", result.algorithm()).setParameter("s", result.seed())
				.setParameter("g", digest).setParameter("k", json.writeValueAsString(result.skipped()))
				.setParameter("i", tag.keyId()).setParameter("m", tag.mac()).executeUpdate();
	}

	private static byte[] sha256(String value) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is not available", ex);
		}
	}

	private void addItem(UUID packId, PackDrawSeal.Item item) {
		em.createNativeQuery("""
				INSERT INTO pack_slot_item (pack_id, position, pack_slot_id, template_id, serial)
				VALUES (:p, :o, :s, :t, :n)
				""").setParameter("p", packId).setParameter("o", item.position()).setParameter("s", item.packSlotId())
				.setParameter("t", item.templateId()).setParameter("n", item.serial()).executeUpdate();
	}
}
