package com.example.collectb.blockchain.service;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

import com.example.collectb.blockchain.model.ChainEventPage;
import com.example.collectb.blockchain.model.MintBatch;
import com.example.collectb.blockchain.model.MintBatchView;
import com.example.collectb.blockchain.model.MintView;
import com.example.collectb.blockchain.model.ProofHash;
import com.example.collectb.blockchain.model.BurnView;
import com.example.collectb.blockchain.model.TransferView;
import com.example.collectb.blockchain.model.WalletAddress;

/**
 * What the platform needs from the chain, whatever the adapter is (D-03: sandbox adapters first, Polygon Amoy before a
 * public launch). Only platform types appear here: no chain-library, provider or key type crosses this port, in either
 * direction. The chain proves; it never holds the collectible (D-04: only the issuance hash and the initial passport
 * version hash go on-chain, never personal data).
 *
 * <p><b>Idempotency.</b> Every call that changes something takes a key, stable per intent (the issuance request id,
 * the pack id). One key namespace covers {@code submitMint} and {@code submitMintBatch}. The same key with the same
 * content returns the same result and submits nothing more; the same key with different content is an
 * {@link IdempotencyConflictException}. In addition there is at most one live mint per ADC: while an ADC's latest
 * mint is not FAILED, a submit for that ADC under another key returns that mint and submits nothing; after FAILED a
 * new key starts a new attempt and {@link #findMint} returns the latest attempt. (The ADC's own FAILED-to-SUBMITTED
 * retry maps to such a new attempt.)
 *
 * <p><b>Outcomes.</b> Submission is only an intent: a mint is {@code SUBMITTED} until the chain confirms it, and the
 * caller treats it as minted only when its state is {@code CONFIRMED}, which means at least N confirmations (a
 * configuration property, D-03; the views carry it). Callers poll the find methods or read {@link #observedEvents};
 * they never wait inside a database transaction. A well-formed request the chain side then fails shows up as a view
 * in state FAILED with a {@code MintFailure}. A call that cannot be accepted at all throws: a
 * {@link BlockchainUnavailableException} may be retried with the same key, any other {@link BlockchainException} is
 * definitive.
 *
 * <p><b>Order and signing.</b> The caller owns ordering across calls (for example, transfer only after the mint is
 * CONFIRMED). Minting and, later, platform-initiated transfers are signed by the chain side with the platform's
 * operator account; no custody call and no key crosses this port, and the wallet address is the public one the caller
 * got from custody for an ACTIVE wallet.
 *
 * <p><b>Trust and use.</b> The service behind this port trusts its caller: the caller decides which ADC may be minted, to which wallet (an ACTIVE custody wallet of the right owner) and with which hashes, and derives idempotency keys on the server, never from client input. The key namespace is global, so anyone holding a key can read its batch, and a single submit for an ADC that already has a live mint under another key returns that mint without checking that its wallet and hashes are the ones asked for (the view carries neither). A batch containing such an ADC is refused with a {@link MintInFlightException}. Never call the port inside a database transaction: the intent must be durable before the chain is called.
 *
 * <p>Not here yet, and addable without changing what exists: burns, the sealed-pack reveal, registry checkpoints
 * (B-09).
 */
public interface BlockchainPort {

	/**
	 * Submits the mint of one token to {@code wallet}.
	 *
	 * @throws IdempotencyConflictException when the key was used with other content
	 * @throws BlockchainUnavailableException when the outcome is unknown; retry with the same key
	 */
	MintView submitMint(UUID adcId, WalletAddress wallet, ProofHash issuanceHash, ProofHash passportHash,
			String idempotencyKey);

	/**
	 * Submits all tokens of a pack as one logical batch (PK-01/PK-03), retried as a whole under the same key. At most
	 * 500 items. The result is in the order of the batch; see {@link MintBatchView} for mixed outcomes.
	 */
	MintBatchView submitMintBatch(MintBatch batch, String idempotencyKey);

	/** The latest mint attempt of an ADC, empty when none was submitted. */
	Optional<MintView> findMint(UUID adcId);

	/** A batch by its key, so a caller that crashed after submitting can find it again. Empty when unknown. */
	Optional<MintBatchView> findMintBatch(String idempotencyKey);

	/**
	 * Takes a key out of use, so that no mint of {@code adcIds} is ever submitted under it. True when the key is fenced
	 * (by this call or an earlier one) and none of the ADCs has a mint that could still produce a token: a submit under
	 * the key that is still on its way or comes later throws {@link MintKeyFencedException} before the chain is called.
	 * False when a submit registered the key first (it may have reached the chain, whatever its caller was told), and
	 * false, without fencing anything, when one of the ADCs has a mint that is not FAILED under any key.
	 *
	 * <p>This is the only safe proof that no token can appear for these ADCs from this attempt; an empty
	 * {@link #findMintBatch} is a snapshot and proves nothing. It relies on every adapter being called only after the
	 * request is durably registered. Never call it inside a database transaction.
	 */
	boolean fenceMintKey(String idempotencyKey, Collection<UUID> adcIds);

	/** Whether {@link #fenceMintKey} has taken this key out of use. */
	boolean isMintKeyFenced(String idempotencyKey);

	/**
	 * Submits the move of the tokens of {@code adcIds} to {@code to}, as one transaction: all move or none does. They
	 * move from the wallet this context has on record as their owner. Idempotent by key like a mint; while the transfer
	 * is not final no other key can move these tokens, and they belong to {@code to} only once it is CONFIRMED. A new
	 * key for the same tokens is for after the previous one FAILED.
	 *
	 * @throws TransferNotReadyException when the tokens cannot be moved now; nothing was stored under the key
	 * @throws IdempotencyConflictException when the key was used with other content
	 * @throws BlockchainUnavailableException when the outcome is unknown; retry with the same key
	 */
	TransferView submitTransfer(Collection<UUID> adcIds, WalletAddress to, String idempotencyKey);

	/** A transfer by its key, refreshed from the chain while it is not final. Empty when nothing was submitted. */
	Optional<TransferView> findTransfer(String idempotencyKey);

	/**
	 * Destroys the tokens of {@code adcIds}, as one transaction signed by the platform: all are burned or none is,
	 * whoever holds them. Idempotent by key like a mint; while the burn is not final the tokens cannot be moved or
	 * burned under another key. A new key for the same tokens is for after the previous one FAILED.
	 *
	 * @throws BurnNotReadyException when the tokens cannot be burned now; nothing was stored under the key
	 * @throws IdempotencyConflictException when the key was used with other content
	 * @throws BlockchainUnavailableException when the outcome is unknown; retry with the same key
	 */
	BurnView submitBurn(Collection<UUID> adcIds, String idempotencyKey);

	/** A burn by its key, refreshed from the chain while it is not final. Empty when nothing was submitted. */
	Optional<BurnView> findBurn(String idempotencyKey);

	/**
	 * Events seen on-chain, in the order they are delivered after {@code cursor} (the empty string starts at the
	 * beginning; otherwise pass the previous page's {@code nextCursor}, which on an empty page equals the cursor that
	 * was passed). Independent of any submit call, so reconciliation can compare the chain with the platform's records.
	 * Delivery order is not chain order: an event may be delivered again later, for example as REVERTED after a
	 * reorganisation, or out of order; the identity of an event is its transaction hash and log index, and consumers
	 * must treat a repeat as the same event. A cursor stays valid across restarts of the adapter.
	 *
	 * @param limit between 1 and 500
	 * @throws IllegalArgumentException when the limit is out of range
	 */
	ChainEventPage observedEvents(String cursor, int limit);
}
