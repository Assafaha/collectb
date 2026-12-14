package com.example.collectb.commerce.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import com.example.collectb.commerce.service.PaymentReconciliationService;

/** Looks for payments whose report never came (PK-36). */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "collectb.commerce.reconciliation.enabled", matchIfMissing = true)
public class PaymentReconciliationJob {

	private final PaymentReconciliationService reconciliation;

	public PaymentReconciliationJob(PaymentReconciliationService reconciliation) {
		this.reconciliation = reconciliation;
	}

	@Scheduled(fixedDelayString = "${collectb.commerce.reconciliation.interval:PT5M}",
			initialDelayString = "${collectb.commerce.reconciliation.interval:PT5M}")
	public void reconcile() {
		reconciliation.run();
	}
}
