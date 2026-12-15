package com.example.collectb.packmint;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Runs the pack mint (PK-34) on a timer; on only with {@code collectb.pack-mint.enabled=true}. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "collectb.pack-mint.enabled", havingValue = "true")
class PackMintJob {

	private final PackMintOrchestrator orchestrator;

	PackMintJob(PackMintOrchestrator orchestrator) {
		this.orchestrator = orchestrator;
	}

	@Scheduled(fixedDelayString = "${collectb.pack-mint.interval:PT5S}",
			initialDelayString = "${collectb.pack-mint.interval:PT5S}")
	void run() {
		orchestrator.runOnce();
	}
}
