package com.example.collectb.commerce.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import com.example.collectb.commerce.service.PurchaseService;

/** Finishes purchases that a crash or a provider outage left half done. Safe on several instances. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "collectb.commerce.purchase.recovery-enabled", matchIfMissing = true)
public class PurchaseRecoveryJob {

	private final PurchaseService purchases;

	public PurchaseRecoveryJob(PurchaseService purchases) {
		this.purchases = purchases;
	}

	@Scheduled(fixedDelayString = "${collectb.commerce.purchase.recovery-interval:PT30S}")
	public void recover() {
		purchases.recover();
	}
}
