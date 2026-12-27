package com.example.collectb.adc.service;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Which cards their owner could sell at this moment (TR-09): the same rules as {@link CardReservationService}, read
 * without locks. A card in a sealed pack is never among them. Internal: the caller decides who may learn it.
 */
@Service
public class SellableCardService {

	/**
	 * @param heldSince when this owner got the card; anything they said about it earlier no longer counts
	 * @param packId    the opened pack it came from, or null; whether that pack is still paid for is not known here
	 */
	public record SellableCard(UUID adcId, UUID ownerCollectorId, UUID templateId, long serial, Instant heldSince,
			UUID packId) {
	}

	private static final String SELLABLE = """
			SELECT a.adc_id, o.collector_id, a.template_id, a.serial, o.valid_from,
				(SELECT pa.pack_id FROM pack_adc pa WHERE pa.adc_id = a.adc_id)
			FROM adc a JOIN ownership_record o ON o.adc_id = a.adc_id AND o.valid_to IS NULL AND o.status = 'ACTIVE'
			WHERE a.issuance_status = 'ISSUED' AND a.mint_status = 'CONFIRMED' AND a.asset_status = 'ACTIVE'
				AND NOT EXISTS (SELECT 1 FROM pack_adc pa JOIN pack p ON p.pack_id = pa.pack_id
					WHERE pa.adc_id = a.adc_id AND p.pack_status <> 'OPENED')
				AND NOT EXISTS (SELECT 1 FROM card_reservation r WHERE r.adc_id = a.adc_id AND r.status = 'ACTIVE')
				AND NOT EXISTS (SELECT 1 FROM card_transfer t WHERE t.adc_id = a.adc_id AND t.chain_status <> 'CONFIRMED')
				AND NOT EXISTS (SELECT 1 FROM pack_transfer t JOIN pack_adc pa ON pa.pack_id = t.pack_id
					WHERE pa.adc_id = a.adc_id AND t.chain_status <> 'CONFIRMED')
			""";

	private final JdbcClient jdbc;

	public SellableCardService(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Transactional(readOnly = true)
	public List<SellableCard> heldBy(UUID collectorId) {
		return jdbc.sql(SELLABLE + "AND o.collector_id = :c ORDER BY a.serial, a.adc_id").param("c", collectorId)
				.query(SellableCardService::card).list();
	}

	/** Those of the given cards that can be sold, by card id. */
	@Transactional(readOnly = true)
	public Map<UUID, SellableCard> among(Collection<UUID> adcIds) {
		if (adcIds.isEmpty()) {
			return Map.of();
		}
		return jdbc.sql(SELLABLE + "AND a.adc_id IN (:ids)").param("ids", adcIds).query(SellableCardService::card)
				.list().stream().collect(Collectors.toMap(SellableCard::adcId, Function.identity()));
	}

	private static SellableCard card(ResultSet r, int n) throws SQLException {
		return new SellableCard(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getObject(3, UUID.class),
				r.getLong(4), r.getObject(5, OffsetDateTime.class).toInstant(),
				r.getObject(6, UUID.class));
	}
}
