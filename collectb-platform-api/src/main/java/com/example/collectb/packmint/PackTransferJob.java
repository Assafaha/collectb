package com.example.collectb.packmint;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Runs {@link PackTransferOrchestrator} (PK-34b) on a timer; on only with {@code collectb.pack-transfer.enabled=true}. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "collectb.pack-transfer.enabled", havingValue = "true")
class PackTransferJob {

	private final PackTransferOrchestrator orchestrator;

	PackTransferJob(PackTransferOrchestrator orchestrator) {
		this.orchestrator = orchestrator;
	}

	@Scheduled(fixedDelayString = "${collectb.pack-transfer.interval:PT5S}",
			initialDelayString = "${collectb.pack-transfer.interval:PT5S}")
	void run() {
		orchestrator.runOnce();
	}
}
