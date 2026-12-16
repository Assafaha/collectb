package com.example.collectb.commerce.mock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.example.collectb.commerce.service.PurchaseService;
import com.example.collectb.commerce.service.RawProviderEvent;

/**
 * Stands in for the provider's webhooks in a running development app: the mock only queues its events. Exists only with
 * the mock provider, which cannot start in production. A lost event is recovered by the recovery and reconciliation
 * jobs.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "collectb.commerce.payment.provider", havingValue = "mock")
@ConditionalOnProperty(name = "collectb.commerce.payment.mock.auto-deliver", havingValue = "true")
class MockPaymentDelivery {

	private static final Logger log = LoggerFactory.getLogger(MockPaymentDelivery.class);

	private final MockPaymentProvider provider;
	private final PurchaseService purchases;

	MockPaymentDelivery(MockPaymentProvider provider, PurchaseService purchases) {
		this.provider = provider;
		this.purchases = purchases;
	}

	@Scheduled(fixedDelayString = "${collectb.commerce.payment.mock.delivery-interval:PT1S}")
	void deliver() {
		for (RawProviderEvent event : provider.drainEvents()) {
			try {
				purchases.onProviderEvent(event);
			}
			catch (RuntimeException ex) {
				log.warn("Mock payment event not applied: {}", ex.getClass().getSimpleName());
			}
		}
	}
}
