package com.example.collectb.mint;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.example.collectb.adc.service.PackMintService.MintCard;
import com.example.collectb.adc.service.PackMintService.Outcome;
import com.example.collectb.blockchain.model.MintBatch;
import com.example.collectb.blockchain.model.MintBatchView;
import com.example.collectb.blockchain.model.MintFailure;
import com.example.collectb.blockchain.model.MintItem;
import com.example.collectb.blockchain.model.MintState;
import com.example.collectb.blockchain.model.MintView;
import com.example.collectb.blockchain.model.ProofHash;
import com.example.collectb.blockchain.model.WalletAddress;
import com.example.collectb.blockchain.service.BlockchainException;
import com.example.collectb.blockchain.service.BlockchainPort;
import com.example.collectb.blockchain.service.BlockchainUnavailableException;
import com.example.collectb.blockchain.service.IdempotencyConflictException;
import com.example.collectb.blockchain.service.MintInFlightException;
import com.example.collectb.blockchain.service.MintKeyFencedException;
import com.example.collectb.collector.service.CollectorEligibilityPolicy;
import com.example.collectb.collector.service.CollectorEligibilityResult;
import com.example.collectb.custody.model.CustodyWallet;
import com.example.collectb.custody.model.WalletStatus;
import com.example.collectb.custody.service.CustodyPort;

/**
 * The custody and chain side of minting cards, for packs and for direct issuance. It decides what an answer of the chain
 * means, above all when a card may be called failed: only when no token can appear any more. Never call it inside a
 * database transaction.
 */
public final class CardMintGateway {

	private static final Logger log = LoggerFactory.getLogger(CardMintGateway.class);

	/** What became of sending cards to the chain. */
	public enum Submission {
		/** The chain has the batch; its outcome is read later. */
		ACCEPTED,
		/** The chain refused it for good, and the key is now out of use: no token can appear. */
		REFUSED,
		/** The key was out of use already: no token can appear under it. */
		FENCED,
		/** Nothing can be said; the cards stay as they are. */
		UNKNOWN
	}

	private final CustodyPort custody;
	private final BlockchainPort blockchain;
	private final CollectorEligibilityPolicy eligibility;

	public CardMintGateway(CustodyPort custody, BlockchainPort blockchain, CollectorEligibilityPolicy eligibility) {
		this.custody = custody;
		this.blockchain = blockchain;
		this.eligibility = eligibility;
	}

	/** The collector's wallet, made if there is none; empty while the collector is not eligible or it is not ACTIVE. */
	public Optional<WalletAddress> wallet(UUID collectorId, String requestKey) {
		// before custody is asked, which would create the wallet; the mint waits, and is flagged if it waits too long
		if (!(eligibility.evaluate(collectorId) instanceof CollectorEligibilityResult.Eligible)) {
			return Optional.empty();
		}
		CustodyWallet wallet = custody.resolveOrCreateWallet(collectorId, requestKey);
		if (wallet.status() != WalletStatus.ACTIVE) {
			return Optional.empty();
		}
		return custody.findActiveWalletAddress(wallet.walletId()).map(WalletAddress::new);
	}

	/**
	 * Sends the cards as one batch under the key, which is safe to repeat.
	 *
	 * @throws BlockchainUnavailableException the outcome is unknown; repeat it under the same key
	 * @throws MintInFlightException a card has a live mint under another key, so nothing may be called failed
	 */
	public Submission submit(String key, WalletAddress wallet, List<MintCard> cards) {
		List<MintItem> items = cards.stream().map(card -> new MintItem(card.adcId(), wallet,
				new ProofHash(card.issuanceHash()), new ProofHash(card.passportHash()))).toList();
		try {
			blockchain.submitMintBatch(new MintBatch(items), key);
			return Submission.ACCEPTED;
		}
		catch (BlockchainUnavailableException | MintInFlightException e) {
			throw e;
		}
		catch (MintKeyFencedException e) {
			return Submission.FENCED;
		}
		catch (IdempotencyConflictException e) {
			// the key was used before with other content, so an earlier call was accepted: never fail the cards on this
			log.warn("Mint key conflict: key={}", key);
			return Submission.UNKNOWN;
		}
		catch (BlockchainException e) {
			// the cards may fail only if no token can appear, which the fence proves and an empty lookup does not
			return fence(key, cards) ? Submission.REFUSED : Submission.UNKNOWN;
		}
	}

	/** Takes the key out of use; true only if none of the cards can get a token from it any more. */
	public boolean fence(String key, List<MintCard> cards) {
		return blockchain.fenceMintKey(key, cards.stream().map(MintCard::adcId).toList());
	}

	public boolean isFenced(String key) {
		return blockchain.isMintKeyFenced(key);
	}

	/** Whether the chain side has stored a batch under the key. */
	public boolean isKnown(String key) {
		return blockchain.findMintBatch(key).isPresent();
	}

	/** Whether the batch failed because the chain side refused it, and not on the chain. */
	public boolean isRejected(String key) {
		return blockchain.findMintBatch(key).filter(batch -> batch.items().stream()
				.allMatch(item -> item.failure() == MintFailure.REJECTED)).isPresent();
	}

	/**
	 * What the chain says about each card of the batch; empty if it does not know the batch. A card is FAILED only once the
	 * whole batch is settled, and one that is still open is left out.
	 */
	public Optional<Map<UUID, Outcome>> outcomes(String key) {
		Optional<MintBatchView> batch = blockchain.findMintBatch(key);
		if (batch.isEmpty()) {
			return Optional.empty();
		}
		Map<UUID, Outcome> outcomes = new HashMap<>();
		boolean settled = batch.get().settled();
		for (MintView item : batch.get().items()) {
			if (item.state() == MintState.CONFIRMED) {
				outcomes.put(item.adcId(), Outcome.CONFIRMED);
			}
			else if (item.state() == MintState.FAILED && settled) {
				outcomes.put(item.adcId(), Outcome.FAILED);
			}
		}
		return Optional.of(outcomes);
	}
}
