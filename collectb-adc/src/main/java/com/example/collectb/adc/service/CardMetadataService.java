package com.example.collectb.adc.service;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The metadata file of every card (CAT-09). A card gets its public token the moment it is created ({@link #reserve}),
 * and the file is written afterwards by {@link #generatePending}, with no transaction open while the storage is called.
 * The file and its SHA-256 are written once; a retry after a crash writes an unreferenced copy at worst.
 *
 * <p>The token is a bearer secret while a pack is sealed: it never appears in a log, a response of a sealed pack or an
 * event. {@link #findServed} answers only for a card that is issued and whose pack, if it has one, is open.
 */
@Service
public class CardMetadataService {

	private static final Logger log = LoggerFactory.getLogger(CardMetadataService.class);

	/** 32 random bytes in base64url without padding. */
	private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
	private static final long MAX_FILE_BYTES = 256L * 1024;
	private static final SecureRandom RANDOM = new SecureRandom();

	@PersistenceContext
	private EntityManager em;

	private final CardTemplateFactsPort facts;
	private final CardMetadataStore store;
	private final TransactionTemplate tx;

	public CardMetadataService(CardTemplateFactsPort facts, CardMetadataStore store,
			PlatformTransactionManager transactions) {
		this.facts = facts;
		this.store = store;
		this.tx = new TransactionTemplate(transactions);
	}

	/**
	 * Gives the card its public token, in the transaction that creates the card. Repeating it changes nothing. Any
	 * code that creates a card must call this in the same transaction.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void reserve(UUID adcId, UUID brandId) {
		em.createNativeQuery("""
				INSERT INTO card_metadata (adc_id, brand_id, public_token, document_version)
				VALUES (:a, :b, :t, :v) ON CONFLICT (adc_id) DO NOTHING
				""").setParameter("a", adcId).setParameter("b", brandId).setParameter("t", newToken())
				.setParameter("v", CardMetadataDocument.VERSION).executeUpdate();
	}

	/** Writes the file of up to {@code limit} cards that have none; a card that fails is left for the next run. */
	public int generatePending(int limit) {
		List<UUID> pending = tx.execute(status -> em.createNativeQuery("""
				SELECT adc_id FROM card_metadata WHERE generated_at IS NULL ORDER BY created_at, adc_id LIMIT :n
				""", UUID.class).setParameter("n", limit).getResultList());
		int written = 0;
		for (UUID adcId : pending == null ? List.<UUID>of() : pending) {
			try {
				if (generate(adcId)) {
					written++;
				}
			}
			catch (RuntimeException e) {
				// the reason is not logged with the card's token; the card stays pending and is tried again
				log.warn("Card metadata could not be written yet: adc={} {}", adcId, e.getClass().getSimpleName());
			}
		}
		return written;
	}

	/** Writes the missing files of one pack's cards; true when every card of the pack has its file. */
	public boolean ensureGenerated(UUID packId) {
		List<UUID> missing = tx.execute(status -> em.createNativeQuery("""
				SELECT p.adc_id FROM pack_adc p JOIN card_metadata m ON m.adc_id = p.adc_id
				WHERE p.pack_id = :p AND m.generated_at IS NULL ORDER BY p.adc_id
				""", UUID.class).setParameter("p", packId).getResultList());
		boolean complete = Boolean.TRUE.equals(tx.execute(status -> ((Number) em.createNativeQuery("""
				SELECT count(*) FROM pack_adc p LEFT JOIN card_metadata m ON m.adc_id = p.adc_id
				WHERE p.pack_id = :p AND m.adc_id IS NULL
				""").setParameter("p", packId).getSingleResult()).longValue() == 0));
		for (UUID adcId : missing == null ? List.<UUID>of() : missing) {
			complete &= ensureCardGenerated(adcId);
		}
		return complete;
	}

	/** Writes the file of one card if it is missing; true when the card has its file. */
	public boolean ensureCardGenerated(UUID adcId) {
		try {
			return generate(adcId) || hashOf(adcId).isPresent();
		}
		catch (RuntimeException e) {
			log.warn("Card metadata could not be written yet: adc={} {}", adcId, e.getClass().getSimpleName());
			return false;
		}
	}

	/** Cards whose file is still missing after {@code minutes}, for the stuck alert. */
	@Transactional(readOnly = true)
	public List<UUID> overdue(int minutes) {
		return em.createNativeQuery("""
				SELECT adc_id FROM card_metadata WHERE generated_at IS NULL
				AND created_at < now() - make_interval(mins => :m) ORDER BY created_at, adc_id LIMIT 100
				""", UUID.class).setParameter("m", minutes).getResultList();
	}

	private boolean generate(UUID adcId) {
		Object[] card = tx.execute(status -> {
			List<?> rows = em.createNativeQuery("""
					SELECT a.template_id, a.brand_id, a.serial FROM adc a JOIN card_metadata m ON m.adc_id = a.adc_id
					WHERE a.adc_id = :a AND m.generated_at IS NULL
					""").setParameter("a", adcId).getResultList();
			return rows.isEmpty() ? null : (Object[]) rows.get(0);
		});
		if (card == null) {
			return false;
		}
		UUID templateId = (UUID) card[0];
		UUID brandId = (UUID) card[1];
		long serial = ((Number) card[2]).longValue();
		byte[] bytes = CardMetadataDocument.build(facts.facts(templateId), adcId, serial);
		String sha256 = sha256(bytes);
		CardMetadataStore.Stored stored = store.put(brandId, "card.json", bytes);
		if (!sha256.equals(stored.sha256())) {
			throw new IllegalStateException("The stored metadata file does not match what was written");
		}
		Integer updated = tx.execute(status -> em.createNativeQuery("""
				UPDATE card_metadata SET storage_key = :k, metadata_hash = :h, content_length = :n, generated_at = now()
				WHERE adc_id = :a AND storage_key IS NULL
				""").setParameter("k", stored.key()).setParameter("h", sha256).setParameter("n", bytes.length)
				.setParameter("a", adcId).executeUpdate());
		return updated != null && updated > 0;
	}

	/**
	 * The file behind a token, if it may be shown: it is written, the card is issued, and the pack of the card, if any,
	 * is open. Every other case, including a token that does not exist, is the same empty answer.
	 */
	public Optional<ServedFile> findServed(String token) {
		if (token == null || !TOKEN.matcher(token).matches()) {
			return Optional.empty();
		}
		// the query runs in its own short transaction; the storage is read after it, so no connection is held during the I/O
		List<?> rows = tx.execute(status -> em.createNativeQuery("""
				SELECT m.brand_id, m.storage_key, m.metadata_hash
				FROM card_metadata m JOIN adc a ON a.adc_id = m.adc_id
				LEFT JOIN pack_adc pa ON pa.adc_id = m.adc_id LEFT JOIN pack p ON p.pack_id = pa.pack_id
				WHERE m.public_token = :t AND m.generated_at IS NOT NULL AND a.issuance_status = 'ISSUED'
				AND (pa.adc_id IS NULL OR p.pack_status = 'OPENED')
				""").setParameter("t", token).getResultList());
		if (rows == null || rows.isEmpty()) {
			return Optional.empty();
		}
		Object[] row = (Object[]) rows.get(0);
		byte[] bytes = store.read((UUID) row[0], (String) row[1]);
		if (bytes.length > MAX_FILE_BYTES || !sha256(bytes).equals(row[2])) {
			throw new IllegalStateException("A stored card metadata file does not match its hash");
		}
		return Optional.of(new ServedFile(bytes, (String) row[2]));
	}

	public record ServedFile(byte[] bytes, String sha256) {
	}

	/** The file hash recorded for a card, once written (for the on-chain reveal and for tests). */
	@Transactional(readOnly = true)
	public Optional<String> hashOf(UUID adcId) {
		List<?> rows = em.createNativeQuery("SELECT metadata_hash FROM card_metadata WHERE adc_id = :a "
				+ "AND metadata_hash IS NOT NULL").setParameter("a", adcId).getResultList();
		return rows.isEmpty() ? Optional.empty() : Optional.of((String) rows.get(0));
	}

	private static String newToken() {
		byte[] random = new byte[32];
		RANDOM.nextBytes(random);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(random);
	}

	static String sha256(byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
