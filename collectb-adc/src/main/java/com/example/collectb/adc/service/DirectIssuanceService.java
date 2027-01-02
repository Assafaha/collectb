package com.example.collectb.adc.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.adc.entity.Adc;
import com.example.collectb.adc.entity.IssuanceRequest;
import com.example.collectb.adc.model.IssuanceStatus;
import com.example.collectb.adc.model.MintStatus;
import com.example.collectb.adc.service.PackMintService.MintCard;
import com.example.collectb.adc.service.PackMintService.Outcome;

/**
 * The ADC context's side of issuing one card directly to a collector, without a pack (A-12). It keeps the card and its
 * mint attempts ({@code issuance_mint}) and knows nothing of custody, the chain or who may ask; the platform API
 * composes it with those, and with the events, which is why every change runs in the caller's transaction.
 *
 * <p>Every change to an existing card locks the card first, then its attempt. The card is marked SUBMITTED before the
 * chain is called, so it cannot be cancelled while a token may appear. A failed mint is tried again only when the brand
 * asks for it.
 *
 * <p>Only a card with an accepted issuance request is known here. A card from a pack never is, not even to its brand.
 */
@Service
public class DirectIssuanceService {

	/** Why a mint failed. Stored, and sent in an event. */
	public enum FailureCode {
		/** The chain took the mint and it failed there. */
		FAILED_ON_CHAIN,
		/** The chain side refused the mint. */
		REFUSED,
		/** The mint was given up before it reached the chain, and the run stopped before it could store why. */
		NOT_SENT,
		/** The collector could not receive the card any more when it was to be sent. */
		RECIPIENT_UNAVAILABLE
	}

	/** A directly issued card with its latest mint attempt. */
	public record Issuance(UUID adcId, UUID brandId, UUID templateId, UUID collectorId, long serial,
			IssuanceStatus status, MintStatus mintStatus, int attempt) {
	}

	/**
	 * @param changed false when the request was a repeat and nothing happened
	 * @param before how the card was; null for a new one
	 */
	public record Result(Issuance issuance, boolean changed, Issuance before) {
	}

	/** An open attempt. The correlation id is that of the request that started it. */
	public record OpenAttempt(UUID adcId, UUID collectorId, int attempt, String key, String status, UUID correlationId) {
	}

	@PersistenceContext
	private EntityManager em;

	private final IssuanceRequestService requests;
	private final EditionAllocationService editions;
	private final OwnershipLedgerService ownership;
	private final CardMetadataService cardMetadata;
	private final CardProofService proofs;
	private final CardCancellation cancellation;

	public DirectIssuanceService(IssuanceRequestService requests, EditionAllocationService editions,
			OwnershipLedgerService ownership, CardMetadataService cardMetadata, CardProofService proofs,
			CardCancellation cancellation) {
		this.requests = requests;
		this.editions = editions;
		this.ownership = ownership;
		this.cardMetadata = cardMetadata;
		this.proofs = proofs;
		this.cancellation = cancellation;
	}

	/**
	 * What an earlier request under this key led to.
	 *
	 * @throws IdempotencyKeyConflictException the key was used for another template or collector
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<Issuance> findByRequest(UUID brandId, UUID userId, String idempotencyKey, UUID templateId,
			UUID collectorId) {
		return requests.find(brandId, userId, idempotencyKey, templateId, collectorId).map(IssuanceRequest::getAdcId)
				.map(adcId -> issuance(em.find(Adc.class, adcId)));
	}

	/**
	 * Creates the card, owned by the collector and pending, with its serial, proof and first mint attempt. The caller has
	 * checked the template and the collector in this transaction. Of several requests at once under the same key one
	 * creates the card and the others get it.
	 *
	 * @throws EditionSoldOutException no serial is left
	 * @throws IdempotencyKeyConflictException as {@link #findByRequest}
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Result issue(UUID brandId, UUID userId, String idempotencyKey, UUID templateId, UUID collectorId,
			UUID correlationId) {
		// waits for another request under the same key to finish
		IssuanceRequest request = requests.register(brandId, userId, idempotencyKey, templateId, collectorId).request();
		if (request.getAdcId() != null) {
			return new Result(issuance(em.find(Adc.class, request.getAdcId())), false, null);
		}
		Adc card = Adc.pending(templateId, brandId, collectorId, editions.claimHighest(templateId));
		em.persist(card);
		em.flush();
		editions.attach(templateId, card.getSerial(), card.getAdcId());
		cardMetadata.reserve(card.getAdcId(), brandId);
		proofs.ensure(card);
		ownership.openInitial(card.getAdcId(), collectorId, null, Instant.now());
		request.accept(card.getAdcId());
		startAttempt(card.getAdcId(), 1, correlationId);
		return new Result(issuance(card), true, null);
	}

	/** @throws IssuanceNotFoundException the brand issued no card with this id directly */
	@Transactional(readOnly = true)
	public Issuance get(UUID brandId, UUID adcId) {
		requireDirect(adcId);
		Adc card = em.find(Adc.class, adcId);
		if (!card.getBrandId().equals(brandId)) {
			throw new IssuanceNotFoundException();
		}
		return issuance(card);
	}

	/**
	 * Starts another mint of a card whose issuance failed, with the same serial and hashes and a new key.
	 *
	 * @param attempt the failed attempt the caller saw, so that a repeated request starts one
	 * @throws IssuanceNotFoundException as {@link #get}
	 * @throws IssuanceConflictException the issuance has not failed, or a later attempt exists
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Result retry(UUID adcId, int attempt, UUID correlationId) {
		Adc card = lock(adcId);
		Issuance before = issuance(card);
		int latest = before.attempt();
		if (attempt >= 1 && attempt == latest - 1 && card.getIssuanceStatus() != IssuanceStatus.CANCELLED) {
			return new Result(before, false, before);
		}
		if (attempt != latest || card.getIssuanceStatus() != IssuanceStatus.ISSUANCE_FAILED) {
			throw new IssuanceConflictException("Only an issuance that failed can be tried again");
		}
		card.transitionIssuance(IssuanceStatus.PENDING_ISSUANCE, null);
		em.flush();
		startAttempt(adcId, attempt + 1, correlationId);
		return new Result(issuance(card), true, before);
	}

	/**
	 * Gives up an issuance while no token can appear: the collector loses the card and its serial is free again (D-01).
	 *
	 * @throws IssuanceNotFoundException as {@link #get}
	 * @throws IssuanceConflictException the card is issued, or its mint is on its way
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Result cancel(UUID adcId) {
		Adc card = lock(adcId);
		Issuance before = issuance(card);
		if (card.getIssuanceStatus() == IssuanceStatus.CANCELLED) {
			return new Result(before, false, before);
		}
		if (card.getMintStatus() == MintStatus.SUBMITTED) {
			throw new IssuanceConflictException("The card is being confirmed. Try again later.");
		}
		if (card.getIssuanceStatus() == IssuanceStatus.ISSUED) {
			throw new IssuanceConflictException("The card is issued and can no longer be cancelled");
		}
		em.createNativeQuery("UPDATE issuance_mint SET mint_status = 'CANCELLED', updated_at = now(), stuck_at = NULL "
				+ "WHERE adc_id = :a AND mint_status = 'PENDING'").setParameter("a", adcId).executeUpdate();
		cancellation.cancel(card, true, Instant.now());
		return new Result(issuance(card), true, before);
	}

	@Transactional(readOnly = true)
	public List<OpenAttempt> openAttempts(int limit) {
		List<?> rows = em.createNativeQuery("""
				SELECT m.adc_id, a.initial_collector_id, m.attempt, m.idempotency_key, m.mint_status, m.correlation_id
				FROM issuance_mint m JOIN adc a ON a.adc_id = m.adc_id
				WHERE m.mint_status IN ('PENDING', 'SUBMITTING', 'SUBMITTED') ORDER BY m.updated_at LIMIT :n
				""").setParameter("n", limit).getResultList();
		return rows.stream().map(Object[].class::cast).map(r -> new OpenAttempt((UUID) r[0], (UUID) r[1],
				((Number) r[2]).intValue(), (String) r[3], (String) r[4], (UUID) r[5])).toList();
	}

	/** Writes the card's metadata file if it is missing (CAT-09); calls the storage, so not inside a transaction. */
	public boolean ensureCardFile(UUID adcId) {
		return cardMetadata.ensureCardGenerated(adcId);
	}

	/** What is sent to the chain for a card. */
	@Transactional(readOnly = true)
	public List<MintCard> mintCard(UUID adcId) {
		return proofs.mintCards(List.of(adcId));
	}

	/** PENDING to SUBMITTING, before the chain is called; false if the attempt is no longer PENDING. */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean prepare(UUID adcId, int attempt) {
		Adc card = lock(adcId);
		if (!"PENDING".equals(lockAttempt(adcId, attempt))) {
			return false; // cancelled meanwhile
		}
		card.transitionMint(MintStatus.SUBMITTED);
		em.flush();
		setStatus(adcId, attempt, "SUBMITTING", null);
		return true;
	}

	/** SUBMITTING to SUBMITTED, once the chain has the mint. That says nothing about its outcome. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void submitted(UUID adcId, int attempt) {
		lock(adcId);
		if ("SUBMITTING".equals(lockAttempt(adcId, attempt))) {
			setStatus(adcId, attempt, "SUBMITTED", null);
		}
	}

	/** The chain confirmed the token: the card is issued and its serial taken for good. Empty if it was settled before. */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<Issuance> confirm(UUID adcId, int attempt) {
		return settle(adcId, attempt, Outcome.CONFIRMED, null);
	}

	/**
	 * The mint failed. The caller must know that no token can appear any more: the chain said so, or the key is fenced.
	 * Empty if the attempt was settled before.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<Issuance> fail(UUID adcId, int attempt, FailureCode code) {
		return settle(adcId, attempt, Outcome.FAILED, code);
	}

	private Optional<Issuance> settle(UUID adcId, int attempt, Outcome outcome, FailureCode code) {
		Adc card = lock(adcId);
		String status = lockAttempt(adcId, attempt);
		if (!"SUBMITTING".equals(status) && !"SUBMITTED".equals(status)) {
			return Optional.empty(); // a late answer for an attempt that is settled
		}
		if (outcome == Outcome.CONFIRMED) {
			card.transitionMint(MintStatus.CONFIRMED);
			card.transitionIssuance(IssuanceStatus.ISSUED, null);
			em.flush();
			editions.confirm(adcId);
			setStatus(adcId, attempt, "CONFIRMED", null);
		}
		else {
			card.transitionMint(MintStatus.FAILED);
			card.transitionIssuance(IssuanceStatus.ISSUANCE_FAILED, code.name());
			em.flush();
			setStatus(adcId, attempt, "FAILED", code);
		}
		return Optional.of(issuance(card));
	}

	/** Moves an attempt that could not progress to the back of the queue, so it cannot starve the others. */
	@Transactional
	public void touch(UUID adcId, int attempt) {
		em.createNativeQuery("UPDATE issuance_mint SET updated_at = now() WHERE adc_id = :a AND attempt = :n")
				.setParameter("a", adcId).setParameter("n", attempt).executeUpdate();
	}

	/** Flags, and returns, the open attempts that newly have not moved for {@code after}. They are still worked on. */
	@Transactional
	public List<OpenAttempt> markStuck(Duration after) {
		List<?> rows = em.createNativeQuery("""
				UPDATE issuance_mint m SET stuck_at = now() FROM adc a
				WHERE a.adc_id = m.adc_id AND m.stuck_at IS NULL AND m.mint_status IN ('PENDING', 'SUBMITTING', 'SUBMITTED')
				AND m.progressed_at < now() - make_interval(secs => :seconds)
				RETURNING m.adc_id, a.initial_collector_id, m.attempt, m.idempotency_key, m.mint_status, m.correlation_id
				""").setParameter("seconds", (double) after.toSeconds()).getResultList();
		List<OpenAttempt> result = new ArrayList<>();
		for (Object row : rows) {
			Object[] r = (Object[]) row;
			result.add(new OpenAttempt((UUID) r[0], (UUID) r[1], ((Number) r[2]).intValue(), (String) r[3],
					(String) r[4], (UUID) r[5]));
		}
		return result;
	}

	private void requireDirect(UUID adcId) {
		if (em.createNativeQuery("SELECT 1 FROM issuance_request WHERE adc_id = :a AND status = 'ACCEPTED'")
				.setParameter("a", adcId).getResultList().isEmpty()) {
			throw new IssuanceNotFoundException();
		}
	}

	private Adc lock(UUID adcId) {
		requireDirect(adcId);
		em.createNativeQuery("SELECT 1 FROM adc WHERE adc_id = :a FOR UPDATE").setParameter("a", adcId).getResultList();
		Adc card = em.find(Adc.class, adcId);
		em.refresh(card); // the caller may have read it before the lock
		return card;
	}

	private String lockAttempt(UUID adcId, int attempt) {
		return (String) em.createNativeQuery("SELECT mint_status FROM issuance_mint WHERE adc_id = :a AND attempt = :n "
				+ "FOR UPDATE").setParameter("a", adcId).setParameter("n", attempt).getResultList().stream()
				.findFirst().orElse(null);
	}

	private int latestAttempt(UUID adcId) {
		return ((Number) em.createNativeQuery("SELECT max(attempt) FROM issuance_mint WHERE adc_id = :a")
				.setParameter("a", adcId).getSingleResult()).intValue();
	}

	private void startAttempt(UUID adcId, int attempt, UUID correlationId) {
		em.createNativeQuery("""
				INSERT INTO issuance_mint (adc_id, attempt, idempotency_key, correlation_id) VALUES (:a, :n, :k, :c)
				""").setParameter("a", adcId).setParameter("n", attempt).setParameter("k", key(adcId, attempt))
				.setParameter("c", correlationId).executeUpdate();
	}

	private void setStatus(UUID adcId, int attempt, String status, FailureCode code) {
		em.createNativeQuery("""
				UPDATE issuance_mint SET mint_status = :s, failure_code = CAST(:f AS varchar), updated_at = now(),
					progressed_at = now(), stuck_at = NULL WHERE adc_id = :a AND attempt = :n
				""").setParameter("s", status).setParameter("f", code == null ? null : code.name())
				.setParameter("a", adcId).setParameter("n", attempt).executeUpdate();
	}

	private Issuance issuance(Adc card) {
		return new Issuance(card.getAdcId(), card.getBrandId(), card.getTemplateId(), card.getInitialCollectorId(),
				card.getSerial(), card.getIssuanceStatus(), card.getMintStatus(), latestAttempt(card.getAdcId()));
	}

	static String key(UUID adcId, int attempt) {
		return attempt == 1 ? "adc-mint:" + adcId : "adc-mint:" + adcId + ":" + attempt;
	}
}
