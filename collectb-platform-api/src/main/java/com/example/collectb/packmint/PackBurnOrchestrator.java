package com.example.collectb.packmint;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.example.collectb.adc.service.PackBurnChainService;
import com.example.collectb.adc.service.PackBurnChainService.Head;
import com.example.collectb.adc.service.PackBurnChainService.Work;
import com.example.collectb.blockchain.model.BurnView;
import com.example.collectb.blockchain.model.MintState;
import com.example.collectb.blockchain.service.BlockchainPort;
import com.example.collectb.blockchain.service.BlockchainUnavailableException;
import com.example.collectb.blockchain.service.BurnNotReadyException;

/**
 * Burns the tokens of refunded packs (PK-34c). The refund does not wait for it. Each run moves every open burn one step,
 * with no transaction open: read what the chain module has under the burn's key and record it, or send. A new key is
 * used only after the previous one is recorded FAILED; a timeout or an unknown outcome is retried under the same key.
 * Nobody's eligibility is asked: the platform destroys the token whoever holds it.
 */
@Component
@ConditionalOnProperty(name = "collectb.pack-burn.enabled", havingValue = "true")
public class PackBurnOrchestrator {

	private static final Logger log = LoggerFactory.getLogger(PackBurnOrchestrator.class);

	private final PackBurnChainService burns;
	private final BlockchainPort blockchain;
	private final Duration resubmitAfter;
	private final Duration stuckAfter;

	public PackBurnOrchestrator(PackBurnChainService burns, BlockchainPort blockchain,
			@Value("${collectb.pack-burn.resubmit-after:PT2M}") Duration resubmitAfter,
			@Value("${collectb.pack-burn.stuck-after:PT1H}") Duration stuckAfter) {
		this.burns = burns;
		this.blockchain = blockchain;
		this.resubmitAfter = resubmitAfter;
		this.stuckAfter = stuckAfter;
	}

	/** One pass over the refunded packs with tokens to burn; returns how many were looked at. */
	public int runOnce() {
		if (TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("Do not run the pack burns inside a transaction");
		}
		// after the commit of the flag, so an alert is raised once. The alert is this line: match on pack_burn_stuck
		burns.markStuck(stuckAfter)
				.forEach(stuck -> log.error("pack_burn_stuck pack_id={} status={}", stuck.packId(), stuck.status()));
		List<Head> heads = burns.openHeads(50, resubmitAfter);
		for (Head head : heads) {
			try {
				step(head);
			}
			catch (BlockchainUnavailableException | BurnNotReadyException e) {
				log.info("Pack burn waits, will retry: pack={} {}", head.packId(), e.getClass().getSimpleName());
			}
			catch (RuntimeException e) {
				log.warn("Pack burn step failed: pack={} {}", head.packId(), e.getClass().getSimpleName());
			}
			finally {
				burns.touch(head.packId());
			}
		}
		return heads.size();
	}

	private void step(Head head) {
		Optional<BurnView> known = blockchain.findBurn(head.key());
		if (known.isEmpty()) {
			send(head);
			return;
		}
		BurnView view = known.get();
		if (view.state() == MintState.FAILED && head.status().equals("FAILED")
				|| view.state() == MintState.SUBMITTED
						&& (head.status().equals("PENDING") || view.transactionHash() == null && head.resendDue())) {
			send(head);
		}
		else {
			record(head.packId(), head.attempt(), view, false);
		}
	}

	private void send(Head head) {
		Optional<Work> work = burns.prepare(head.packId(), head.attempt());
		if (work.isEmpty()) {
			return;
		}
		record(head.packId(), work.get().attempt(), blockchain.submitBurn(work.get().adcIds(), work.get().key()), true);
	}

	private void record(UUID packId, int attempt, BurnView view, boolean sent) {
		switch (view.state()) {
			case CONFIRMED -> burns.confirmed(packId, attempt);
			case FAILED -> burns.failed(packId, attempt);
			default -> burns.submitted(packId, attempt, sent);
		}
	}
}
