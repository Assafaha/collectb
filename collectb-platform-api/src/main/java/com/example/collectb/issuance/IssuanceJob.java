package com.example.collectb.issuance;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Runs the direct issuances (A-12) on a timer; on only with {@code collectb.issuance.enabled=true}. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "collectb.issuance.enabled", havingValue = "true")
class IssuanceJob {

	private final IssuanceOrchestrator orchestrator;

	IssuanceJob(IssuanceOrchestrator orchestrator) {
		this.orchestrator = orchestrator;
	}

	@Scheduled(fixedDelayString = "${collectb.issuance.interval:PT5S}",
			initialDelayString = "${collectb.issuance.interval:PT5S}")
	void run() {
		orchestrator.runOnce();
	}
}
