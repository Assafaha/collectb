package com.example.collectb.commerce.config;

import java.time.Instant;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import com.example.collectb.commerce.service.CheckoutHoldService;

/**
 * Gives back holds that ran out, so capacity can lag an expiry by one interval. Safe on several instances: each order
 * is locked with SKIP LOCKED.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "collectb.commerce.hold.sweep-enabled", matchIfMissing = true)
public class HoldExpiryJob {

	private final CheckoutHoldService holds;

	public HoldExpiryJob(CheckoutHoldService holds) {
		this.holds = holds;
	}

	@Scheduled(fixedDelayString = "${collectb.commerce.hold.sweep-interval:PT30S}")
	public void releaseExpired() {
		holds.releaseExpired(Instant.now());
	}
}
