package com.example.collectb.blockchain;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import com.example.collectb.blockchain.service.BlockchainReconciler;

/** Runs the blockchain reconciliation (B-05) on a timer; off with {@code collectb.blockchain.reconciliation.enabled=false}. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "collectb.blockchain.reconciliation.enabled", matchIfMissing = true)
@ConditionalOnProperty(name = "collectb.blockchain.provider", havingValue = "sandbox")
class BlockchainReconciliationJob {

	private final BlockchainReconciler reconciler;
	private final int batch;
	private final Duration resubmitAfter;
	private final Duration unmatchedGrace;

	BlockchainReconciliationJob(BlockchainReconciler reconciler,
			@Value("${collectb.blockchain.reconciliation.batch:100}") int batch,
			@Value("${collectb.blockchain.reconciliation.resubmit-after:PT2M}") Duration resubmitAfter,
			@Value("${collectb.blockchain.reconciliation.unmatched-grace:PT10M}") Duration unmatchedGrace) {
		this.reconciler = reconciler;
		this.batch = batch;
		this.resubmitAfter = resubmitAfter;
		this.unmatchedGrace = unmatchedGrace;
	}

	@Scheduled(fixedDelayString = "${collectb.blockchain.reconciliation.interval:PT30S}",
			initialDelayString = "${collectb.blockchain.reconciliation.interval:PT30S}")
	void reconcile() {
		reconciler.run("platform", batch, resubmitAfter, unmatchedGrace);
	}
}
