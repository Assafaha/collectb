package com.example.collectb.packmint;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Runs {@link PackBurnOrchestrator} (PK-34c) on a timer; on only with {@code collectb.pack-burn.enabled=true}. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "collectb.pack-burn.enabled", havingValue = "true")
class PackBurnJob {

	private final PackBurnOrchestrator orchestrator;

	PackBurnJob(PackBurnOrchestrator orchestrator) {
		this.orchestrator = orchestrator;
	}

	@Scheduled(fixedDelayString = "${collectb.pack-burn.interval:PT5S}",
			initialDelayString = "${collectb.pack-burn.interval:PT5S}")
	void run() {
		orchestrator.runOnce();
	}
}
