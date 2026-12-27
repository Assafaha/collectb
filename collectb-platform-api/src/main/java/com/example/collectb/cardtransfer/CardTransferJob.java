package com.example.collectb.cardtransfer;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Runs {@link CardTransferOrchestrator} (TR-04) on a timer; on only with {@code collectb.card-transfer.enabled=true}.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "collectb.card-transfer.enabled", havingValue = "true")
class CardTransferJob {

	private final CardTransferOrchestrator orchestrator;

	CardTransferJob(CardTransferOrchestrator orchestrator) {
		this.orchestrator = orchestrator;
	}

	@Scheduled(fixedDelayString = "${collectb.card-transfer.interval:PT5S}",
			initialDelayString = "${collectb.card-transfer.interval:PT5S}")
	void run() {
		orchestrator.runOnce();
	}
}
