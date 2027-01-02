package com.example.collectb.adc.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.adc.model.PassportAuthenticity;
import com.example.collectb.adc.model.PassportChangeReason;
import com.example.collectb.adc.model.PassportStatus;

/**
 * The digital passport of a card (A-10): a current row over versions that are written once, which the database enforces.
 * Every change makes a new version; a change of owner is none, because the passport names no owner.
 *
 * <p>Internal, with no authorization of its own. Callers lock the pack and the card first, then the passport. A passport
 * exists before the mint is confirmed, so whoever shows one must also look at the card and its token.
 */
@Service
public class DigitalPassportService {

	/** One version. {@code snapshot} is the exact text that {@code snapshotHash} covers. */
	public record Version(UUID passportId, int number, String snapshot, String snapshotHash, String changeReason) {

		/** The version's lasting name. Where it can be fetched is decided when passports are published. */
		public String snapshotUri() {
			return "urn:collectb:passport:" + passportId + ":" + number;
		}
	}

	@PersistenceContext
	private EntityManager em;

	/**
	 * Makes the passport with version 1, whose hash goes to the chain with the mint. A repeat returns the hash that is
	 * stored, so a retried mint sends the same.
	 *
	 * @throws IllegalStateException the card has a passport over another issuance hash
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public String createInitial(UUID adcId, String issuanceHash) {
		List<?> existing = em.createNativeQuery("""
				SELECT CAST(v.snapshot_hash AS text), CAST(v.snapshot AS jsonb) ->> 'issuanceHash'
				FROM digital_passport p JOIN digital_passport_version v ON v.passport_id = p.passport_id
				WHERE p.adc_id = :a AND v.version_number = 1
				""").setParameter("a", adcId).getResultList();
		if (!existing.isEmpty()) {
			Object[] first = (Object[]) existing.get(0);
			if (!issuanceHash.equals(first[1])) {
				throw new IllegalStateException("ADC " + adcId + " has a passport over another issuance hash");
			}
			return (String) first[0];
		}
		UUID passportId = UUID.randomUUID();
		Instant now = now();
		em.createNativeQuery("""
				INSERT INTO digital_passport (passport_id, adc_id, current_version, authenticity_status, passport_status,
					created_at, updated_at)
				VALUES (:p, :a, 1, :authenticity, :status, CAST(:now AS timestamptz), CAST(:now AS timestamptz))
				""").setParameter("p", passportId).setParameter("a", adcId)
				.setParameter("authenticity", PassportAuthenticity.VERIFIED.name())
				.setParameter("status", PassportStatus.ACTIVE.name()).setParameter("now", now.toString())
				.executeUpdate();
		return insertVersion(passportId, PassportSnapshot.of(passportId, adcId, 1, issuanceHash, null,
				PassportAuthenticity.VERIFIED, PassportStatus.ACTIVE, PassportChangeReason.INITIAL_ISSUANCE, now), 1,
				PassportChangeReason.INITIAL_ISSUANCE, now);
	}

	/** The card was taken back: its passport is revoked and archived. Nothing happens if it is already, or has none. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void revoke(UUID adcId) {
		change(adcId, PassportAuthenticity.REVOKED, PassportStatus.ARCHIVED, PassportChangeReason.REGISTRY_UPDATE);
	}

	/** Every version of the card's passport, the first one first; empty if it has none. */
	@Transactional(readOnly = true)
	public List<Version> versions(UUID adcId) {
		List<?> rows = em.createNativeQuery("""
				SELECT v.passport_id, v.version_number, v.snapshot, CAST(v.snapshot_hash AS text), v.change_reason
				FROM digital_passport p JOIN digital_passport_version v ON v.passport_id = p.passport_id
				WHERE p.adc_id = :a ORDER BY v.version_number
				""").setParameter("a", adcId).getResultList();
		return rows.stream().map(Object[].class::cast).map(r -> new Version((UUID) r[0], ((Number) r[1]).intValue(),
				(String) r[2], (String) r[3], (String) r[4])).toList();
	}

	private void change(UUID adcId, PassportAuthenticity authenticity, PassportStatus status,
			PassportChangeReason reason) {
		// locked first and read after, so a second change sees the version the first one made
		List<?> locked = em.createNativeQuery("""
				SELECT passport_id, current_version, authenticity_status, passport_status FROM digital_passport
				WHERE adc_id = :a FOR UPDATE
				""").setParameter("a", adcId).getResultList();
		if (locked.isEmpty()) {
			return;
		}
		Object[] row = (Object[]) locked.get(0);
		if (authenticity.name().equals(row[2]) && status.name().equals(row[3])) {
			return;
		}
		UUID passportId = (UUID) row[0];
		int current = ((Number) row[1]).intValue();
		Object[] previous = (Object[]) em.createNativeQuery("""
				SELECT CAST(snapshot_hash AS text), CAST(snapshot AS jsonb) ->> 'issuanceHash'
				FROM digital_passport_version WHERE passport_id = :p AND version_number = :v
				""").setParameter("p", passportId).setParameter("v", current).getSingleResult();
		Instant now = now();
		insertVersion(passportId, PassportSnapshot.of(passportId, adcId, current + 1, (String) previous[1],
				(String) previous[0], authenticity, status, reason, now), current + 1, reason, now);
		em.createNativeQuery("""
				UPDATE digital_passport SET current_version = :v, authenticity_status = :authenticity,
					passport_status = :status, updated_at = CAST(:now AS timestamptz) WHERE passport_id = :p
				""").setParameter("v", current + 1).setParameter("authenticity", authenticity.name())
				.setParameter("status", status.name()).setParameter("now", now.toString()).setParameter("p", passportId)
				.executeUpdate();
	}

	private String insertVersion(UUID passportId, PassportSnapshot snapshot, int number, PassportChangeReason reason,
			Instant now) {
		em.createNativeQuery("""
				INSERT INTO digital_passport_version (passport_version_id, passport_id, version_number, schema_version,
					snapshot, snapshot_hash, change_reason, created_at)
				VALUES (:id, :p, :v, :schema, :snapshot, :hash, :reason, CAST(:now AS timestamptz))
				""").setParameter("id", UUID.randomUUID()).setParameter("p", passportId).setParameter("v", number)
				.setParameter("schema", PassportSnapshot.SCHEMA_VERSION).setParameter("snapshot", snapshot.text())
				.setParameter("hash", snapshot.hash()).setParameter("reason", reason.name())
				.setParameter("now", now.toString()).executeUpdate();
		return snapshot.hash();
	}

	/** To the microsecond, which is what the database keeps, so the row and the snapshot say the same time. */
	private static Instant now() {
		return Instant.now().truncatedTo(ChronoUnit.MICROS);
	}
}
