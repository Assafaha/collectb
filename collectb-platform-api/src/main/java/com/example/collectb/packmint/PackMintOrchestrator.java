package com.example.collectb.packmint;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.example.collectb.adc.service.PackMintService;
import com.example.collectb.adc.service.PackMintService.MintCard;
import com.example.collectb.adc.service.PackMintService.OpenAttempt;
import com.example.collectb.adc.service.PackMintService.Outcome;
import com.example.collectb.blockchain.model.WalletAddress;
import com.example.collectb.blockchain.service.BlockchainPort;
import com.example.collectb.blockchain.service.BlockchainUnavailableException;
import com.example.collectb.blockchain.service.MintInFlightException;
import com.example.collectb.collector.service.CollectorEligibilityPolicy;
import com.example.collectb.custody.service.CustodyException;
import com.example.collectb.custody.service.CustodyPort;
import com.example.collectb.mint.CardMintGateway;

/**
 * Mints the ADCs of a filled pack as one batch (PK-34), composing the ADC, custody and blockchain contexts. Each run
 * looks at the open attempts and moves each one a step, with no transaction open (the blockchain port forbids one):
 * PENDING (find the buyer's wallet, store the hashes and mark the cards SUBMITTED), SUBMITTING (send the batch under
 * its key, which is safe to repeat) and SUBMITTED (read the batch and settle every card from it). Whatever cannot be
 * done now (the wallet is not ACTIVE yet, the chain or custody is unavailable) is left as it is and tried again on the
 * next run, so a crash or an outage loses nothing. The tokens go to the wallet of the collector the cards were issued
 * to, and only while that collector is eligible: nothing is created or sent for a suspended, closed or ineligible one.
 * A sealed pack cannot be transferred until this mint confirms (PK-34f); its transfers are sent to the chain after it
 * (a later card).
 */
@Component
@ConditionalOnProperty(name = "collectb.pack-mint.enabled", havingValue = "true")
public class PackMintOrchestrator {

	private static final Logger log = LoggerFactory.getLogger(PackMintOrchestrator.class);

	private final PackMintService mints;
	private final CardMintGateway gateway;
	private final Duration stuckAfter;

	public PackMintOrchestrator(PackMintService mints, CustodyPort custody, BlockchainPort blockchain,
			CollectorEligibilityPolicy eligibility,
			@Value("${collectb.pack-mint.stuck-after:PT1H}") Duration stuckAfter) {
		this.stuckAfter = stuckAfter;
		this.mints = mints;
		this.gateway = new CardMintGateway(custody, blockchain, eligibility);
	}

	/** One pass over the open attempts; returns how many were looked at. */
	public int runOnce() {
		if (TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("Do not run the pack mint inside a transaction");
		}
		// after the commit of the flag, so an alert is raised once. The alert is this line: match on pack_mint_stuck
		mints.markStuck(stuckAfter).forEach(stuck -> log.error("pack_mint_stuck pack_id={} attempt={} status={} reason={}",
				stuck.packId(), stuck.attempt(), stuck.status(), stuck.reason()));
		List<OpenAttempt> open = mints.openAttempts(50);
		for (OpenAttempt attempt : open) {
			try {
				step(attempt);
			}
			catch (BlockchainUnavailableException | MintInFlightException | CustodyException e) {
				log.info("Pack mint waits, will retry: pack={} attempt={} {}", attempt.packId(), attempt.attempt(),
						e.getClass().getSimpleName());
			}
			catch (RuntimeException e) {
				log.warn("Pack mint step failed: pack={} attempt={} {}", attempt.packId(), attempt.attempt(),
						e.getClass().getSimpleName());
			}
			finally {
				mints.touch(attempt.packId(), attempt.attempt());
			}
		}
		return open.size();
	}

	/**
	 * Ends an attempt whose key is fenced, however the run that fenced it stopped: an operator's release becomes
	 * RELEASED, and the fence this job places after a definitive refusal becomes FAILED, which is retried as usual.
	 */
	private void finishFenced(OpenAttempt attempt) {
		if (mints.releaseRequested(attempt.packId(), attempt.attempt())) {
			mints.release(attempt.packId(), attempt.attempt());
		}
		else {
			fail(attempt, mints.cards(attempt.packId(), attempt.attempt()));
		}
	}

	private void fail(OpenAttempt attempt, List<MintCard> cards) {
		Map<UUID, Outcome> failed = new HashMap<>();
		cards.forEach(card -> failed.put(card.adcId(), Outcome.FAILED));
		mints.apply(attempt.packId(), attempt.attempt(), failed);
	}

	private void step(OpenAttempt attempt) {
		// before anything that needs the wallet, which may be the reason the attempt was fenced
		if (!attempt.status().equals("SUBMITTED") && gateway.isFenced(attempt.key())) {
			finishFenced(attempt);
			return;
		}
		switch (attempt.status()) {
			case "PENDING" -> {
				if (mints.cancelUnlessSealed(attempt.packId(), attempt.attempt())) {
					return;
				}
				Optional<WalletAddress> wallet = wallet(attempt.packId());
				if (wallet.isEmpty()) {
					return;
				}
				if (!mints.ensureCardFiles(attempt.packId())) {
					return; // a card is minted only after its metadata file is written (CAT-09); tried again next run
				}
				List<MintCard> cards = mints.prepare(attempt.packId(), attempt.attempt());
				if (!cards.isEmpty()) {
					submit(attempt, wallet.get(), cards);
				}
			}
			case "SUBMITTING" -> {
				Optional<WalletAddress> wallet = wallet(attempt.packId());
				if (wallet.isPresent()) {
					submit(attempt, wallet.get(), mints.cards(attempt.packId(), attempt.attempt()));
				}
				else if (gateway.isKnown(attempt.key())) {
					// the batch is stored, and an earlier call may have got through: follow it to its end. Whether it is sent
					// again is up to reconciliation, which asks EligibleMintResendPolicy first
					mints.submitted(attempt.packId(), attempt.attempt());
				}
			}
			case "SUBMITTED" -> settle(attempt);
			default -> { }
		}
	}

	private Optional<WalletAddress> wallet(UUID packId) {
		return mints.recipient(packId).flatMap(collector -> gateway.wallet(collector, "pack-mint:" + packId));
	}

	private void submit(OpenAttempt attempt, WalletAddress wallet, List<MintCard> cards) {
		switch (gateway.submit(attempt.key(), wallet, cards)) {
			case ACCEPTED -> mints.submitted(attempt.packId(), attempt.attempt());
			case REFUSED -> fail(attempt, cards);
			case FENCED -> finishFenced(attempt);
			case UNKNOWN -> { }
		}
	}

	private void settle(OpenAttempt attempt) {
		Optional<Map<UUID, Outcome>> outcomes = gateway.outcomes(attempt.key());
		if (outcomes.isEmpty()) {
			// the chain does not know the batch (the call was lost): send it again under the same key
			wallet(attempt.packId()).ifPresent(wallet -> submit(attempt, wallet,
					mints.cards(attempt.packId(), attempt.attempt())));
			return;
		}
		mints.apply(attempt.packId(), attempt.attempt(), outcomes.get());
	}
}
