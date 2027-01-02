package com.example.collectb.issuance;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.adc.service.DirectIssuanceService;
import com.example.collectb.adc.service.DirectIssuanceService.FailureCode;
import com.example.collectb.adc.service.DirectIssuanceService.OpenAttempt;
import com.example.collectb.adc.service.PackMintService.MintCard;
import com.example.collectb.adc.service.PackMintService.Outcome;
import com.example.collectb.blockchain.model.WalletAddress;
import com.example.collectb.blockchain.service.BlockchainPort;
import com.example.collectb.blockchain.service.BlockchainUnavailableException;
import com.example.collectb.blockchain.service.MintInFlightException;
import com.example.collectb.collector.service.CollectorEligibilityPolicy;
import com.example.collectb.custody.service.CustodyException;
import com.example.collectb.custody.service.CustodyPort;
import com.example.collectb.mint.CardMintGateway;
import com.example.collectb.outbox.model.CorrelationId;

/**
 * Mints the cards that brands issue directly (A-12), composing the ADC, custody and blockchain contexts. Each run moves every
 * open attempt one step, with no transaction open while custody or the chain is called: PENDING (find the collector's
 * wallet, write the metadata file, mark the card SUBMITTED), SUBMITTING (send it under its key, which is safe to repeat)
 * and SUBMITTED (read the outcome). The card is issued only when the chain has confirmed the token, and failed only when no token
 * can appear any more. Whatever cannot be done now is tried again on the next run.
 *
 * <p>Nothing is sent for a collector who is not eligible. The brand is not checked again: what it was allowed to issue
 * is finished, even if it was suspended since.
 */
@Component
@ConditionalOnProperty(name = "collectb.issuance.enabled", havingValue = "true")
public class IssuanceOrchestrator {

	private static final Logger log = LoggerFactory.getLogger(IssuanceOrchestrator.class);

	private final DirectIssuanceService issuances;
	private final CardMintGateway gateway;
	private final IssuanceEvents events;
	private final TransactionTemplate tx;
	private final Duration stuckAfter;

	public IssuanceOrchestrator(DirectIssuanceService issuances, CustodyPort custody, BlockchainPort blockchain,
			CollectorEligibilityPolicy eligibility, IssuanceEvents events, PlatformTransactionManager transactions,
			@Value("${collectb.issuance.stuck-after:PT1H}") Duration stuckAfter) {
		this.issuances = issuances;
		this.gateway = new CardMintGateway(custody, blockchain, eligibility);
		this.events = events;
		this.tx = new TransactionTemplate(transactions);
		this.stuckAfter = stuckAfter;
	}

	/** One pass over the open attempts; returns how many were looked at. */
	public int runOnce() {
		if (TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("Do not run the issuance inside a transaction");
		}
		// after the commit of the flag, so an alert is raised once. The alert is this line: match on issuance_stuck
		issuances.markStuck(stuckAfter).forEach(stuck -> log.error("issuance_stuck adc_id={} attempt={} status={}",
				stuck.adcId(), stuck.attempt(), stuck.status()));
		List<OpenAttempt> open = issuances.openAttempts(50);
		for (OpenAttempt attempt : open) {
			MDC.put(CorrelationId.MDC_KEY, attempt.correlationId().toString()); // ties the outcome to the request
			try {
				step(attempt);
			}
			catch (BlockchainUnavailableException | MintInFlightException | CustodyException e) {
				log.info("Issuance waits, will retry: adc={} attempt={} {}", attempt.adcId(), attempt.attempt(),
						e.getClass().getSimpleName());
			}
			catch (RuntimeException e) {
				log.warn("Issuance step failed: adc={} attempt={} {}", attempt.adcId(), attempt.attempt(),
						e.getClass().getSimpleName());
			}
			finally {
				MDC.remove(CorrelationId.MDC_KEY); // first: touch can fail too
				issuances.touch(attempt.adcId(), attempt.attempt());
			}
		}
		return open.size();
	}

	private void step(OpenAttempt attempt) {
		switch (attempt.status()) {
			case "PENDING" -> {
				Optional<WalletAddress> wallet = wallet(attempt);
				// a card is minted only after its metadata file is written (CAT-09)
				if (wallet.isPresent() && issuances.ensureCardFile(attempt.adcId())
						&& Boolean.TRUE.equals(tx.execute(s -> issuances.prepare(attempt.adcId(), attempt.attempt())))) {
					submit(attempt, wallet.get());
				}
			}
			case "SUBMITTING" -> {
				if (gateway.isFenced(attempt.key())) {
					fail(attempt, FailureCode.NOT_SENT); // the run that fenced it stopped before it could say why
					return;
				}
				Optional<WalletAddress> wallet = wallet(attempt);
				if (wallet.isPresent()) {
					submit(attempt, wallet.get());
				}
				else if (gateway.isKnown(attempt.key())) {
					// an earlier call got through: follow it to its end. Whether it is sent again is up to reconciliation,
					// which asks EligibleMintResendPolicy first
					submitted(attempt);
				}
				else if (gateway.fence(attempt.key(), issuances.mintCard(attempt.adcId()))) {
					fail(attempt, FailureCode.RECIPIENT_UNAVAILABLE);
				}
			}
			case "SUBMITTED" -> {
				Optional<Map<UUID, Outcome>> outcomes = gateway.outcomes(attempt.key());
				if (outcomes.isEmpty()) {
					// the chain does not know the mint (the call was lost): send it again under the same key
					wallet(attempt).ifPresent(wallet -> submit(attempt, wallet));
					return;
				}
				switch (outcomes.get().getOrDefault(attempt.adcId(), Outcome.OPEN)) {
					case CONFIRMED -> tx.executeWithoutResult(s ->
							issuances.confirm(attempt.adcId(), attempt.attempt()).ifPresent(events::issued));
					case FAILED -> fail(attempt, gateway.isRejected(attempt.key()) ? FailureCode.REFUSED : FailureCode.FAILED_ON_CHAIN);
					case OPEN -> { }
				}
			}
			default -> { }
		}
	}

	private Optional<WalletAddress> wallet(OpenAttempt attempt) {
		return gateway.wallet(attempt.collectorId(), attempt.key());
	}

	private void submit(OpenAttempt attempt, WalletAddress wallet) {
		List<MintCard> card = issuances.mintCard(attempt.adcId());
		switch (gateway.submit(attempt.key(), wallet, card)) {
			case ACCEPTED -> submitted(attempt);
			case REFUSED -> fail(attempt, FailureCode.REFUSED);
			case FENCED -> fail(attempt, FailureCode.NOT_SENT);
			case UNKNOWN -> { }
		}
	}

	private void submitted(OpenAttempt attempt) {
		tx.executeWithoutResult(s -> issuances.submitted(attempt.adcId(), attempt.attempt()));
	}

	private void fail(OpenAttempt attempt, FailureCode code) {
		tx.executeWithoutResult(s -> issuances.fail(attempt.adcId(), attempt.attempt(), code)
				.ifPresent(issuance -> events.failed(issuance, code)));
	}
}
