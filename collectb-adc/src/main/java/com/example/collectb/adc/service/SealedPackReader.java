package com.example.collectb.adc.service;

import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import com.example.collectb.adc.service.PackIntegrityException.Reason;

/**
 * The only way to learn what a pack holds (PK-23): the items come back only if they and the draw record still match the
 * seal made at hold time. Filling and opening (PK-31 on) call this in their own transaction and use what it returns,
 * never reading {@code pack_slot_item} again. It says nothing about entitlement: status, order, payment and reserved
 * serials are the caller's to check. Internal, with no authorization of its own.
 */
@Service
public class SealedPackReader {

	private static final Logger log = LoggerFactory.getLogger(SealedPackReader.class);

	@PersistenceContext
	private EntityManager em;

	private final PackDrawSeal seal;
	private final JsonMapper json;

	public SealedPackReader(PackDrawSeal seal, JsonMapper json) {
		this.seal = seal;
		this.json = json;
	}

	/**
	 * The order and buyer are the ones the pack was held for, taken from the purchase being served: the seal covers
	 * them, so another pack put on an order, or an order moved to another buyer, is refused.
	 *
	 * @throws PackIntegrityException a record is missing or changed; nothing is repaired or sealed again
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public List<PackDrawSeal.Item> verifiedContents(UUID packId, UUID orderId, UUID buyerCollectorId) {
		Object[] pack = row(packId, """
				SELECT pack_definition_id, brand_id FROM pack WHERE pack_id = :p FOR UPDATE
				""");
		Object[] record = row(packId, """
				SELECT d.algorithm, d.seed, i.input, CAST(d.skipped AS text), d.mac_key_id, d.mac
				FROM pack_draw d JOIN pack_draw_input i ON i.input_digest = d.input_digest
				WHERE d.pack_id = :p
				""");
		List<?> rows = em.createNativeQuery("""
				SELECT position, pack_slot_id, template_id, serial FROM pack_slot_item
				WHERE pack_id = :p ORDER BY position
				""").setParameter("p", packId).getResultList();
		List<PackDrawSeal.Item> items = rows.stream().map(Object[].class::cast)
				.map(r -> new PackDrawSeal.Item(((Number) r[0]).intValue(), (UUID) r[1], (UUID) r[2],
						((Number) r[3]).longValue()))
				.toList();
		PackDrawSeal.Contents contents = new PackDrawSeal.Contents(packId, (UUID) pack[0], (UUID) pack[1], orderId,
				buyerCollectorId, (String) record[0], (byte[]) record[1], (String) record[2], skipped(packId, (String) record[3]),
				items);
		boolean matches;
		try {
			matches = seal.matches(contents, new PackDrawSeal.Tag((String) record[4], (byte[]) record[5]));
		}
		catch (PackIntegrityException ex) {
			throw failed(packId, ex.reason());
		}
		if (!matches) {
			throw failed(packId, Reason.MISMATCH);
		}
		return items;
	}

	private Object[] row(UUID packId, String sql) {
		List<?> rows = em.createNativeQuery(sql).setParameter("p", packId).getResultList();
		if (rows.isEmpty()) {
			throw failed(packId, Reason.RECORD_MISSING);
		}
		return (Object[]) rows.get(0);
	}

	private List<UUID> skipped(UUID packId, String text) {
		try {
			List<UUID> skipped = json.readValue(text, new TypeReference<List<UUID>>() {
			});
			if (skipped != null && skipped.stream().allMatch(java.util.Objects::nonNull)) {
				return skipped;
			}
		}
		catch (JacksonException ex) {
			// not rethrown: the message could quote the contents
		}
		throw failed(packId, Reason.MALFORMED);
	}

	private static PackIntegrityException failed(UUID packId, Reason reason) {
		log.error("ALERT pack-integrity packId={} reason={}", packId, reason);
		return new PackIntegrityException(packId, reason);
	}
}
