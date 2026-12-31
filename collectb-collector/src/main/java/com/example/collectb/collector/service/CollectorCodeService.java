package com.example.collectb.collector.service;

import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The code a collector hands to someone who wants to send them something (TR-05). It is the only way to name another
 * collector, so nobody can browse or guess accounts: 12 random characters are about 59 bits.
 */
@Service
public class CollectorCodeService {

	/** Without I, L, O, 0 and 1, which are easily misread. Keep in step with ck_collector_code. */
	private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
	private static final int LENGTH = 12;

	private final SecureRandom random = new SecureRandom();
	private final CollectorService collectors;

	@PersistenceContext
	private EntityManager em;

	public CollectorCodeService(CollectorService collectors) {
		this.collectors = collectors;
	}

	/** The user's own code, made the first time it is asked for. */
	@Transactional
	public String codeOf(UUID userId) {
		UUID collectorId = collectors.getByUserId(userId).getCollectorId();
		em.createNativeQuery("INSERT INTO collector_code (collector_id, code) VALUES (:c, :code) ON CONFLICT (collector_id) DO NOTHING")
				.setParameter("c", collectorId).setParameter("code", newCode()).executeUpdate();
		return (String) em.createNativeQuery("SELECT code FROM collector_code WHERE collector_id = :c")
				.setParameter("c", collectorId).getSingleResult();
	}

	/** Replaces the user's code. The old one names nobody from now on. */
	@Transactional
	public String renew(UUID userId) {
		String code = newCode();
		em.createNativeQuery("""
				INSERT INTO collector_code (collector_id, code) VALUES (:c, :code)
				ON CONFLICT (collector_id) DO UPDATE SET code = excluded.code, created_at = now()
				""").setParameter("c", collectors.getByUserId(userId).getCollectorId()).setParameter("code", code)
				.executeUpdate();
		return code;
	}

	/** Whose code it is. Says nothing about whether they may receive anything. */
	@Transactional(readOnly = true)
	public Optional<UUID> findCollector(String code) {
		String wanted = normalize(code);
		if (!wanted.matches("[" + ALPHABET + "]{" + LENGTH + "}")) {
			return Optional.empty();
		}
		List<?> found = em.createNativeQuery("SELECT collector_id FROM collector_code WHERE code = :code", UUID.class)
				.setParameter("code", wanted).getResultList();
		return found.stream().map(UUID.class::cast).findFirst();
	}

	/** As it is stored: upper case, without the dashes and spaces people type. */
	public static String normalize(String code) {
		return code.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
	}

	private String newCode() {
		StringBuilder code = new StringBuilder(LENGTH);
		for (int i = 0; i < LENGTH; i++) {
			code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
		}
		return code.toString();
	}
}
