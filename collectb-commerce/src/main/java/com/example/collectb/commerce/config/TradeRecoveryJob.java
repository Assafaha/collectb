package com.example.collectb.commerce.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import com.example.collectb.commerce.service.TradeService;

/** Ends unpaid sales between collectors and finishes interrupted ones (TR-10). Safe on several instances. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "collectb.commerce.trade.recovery-enabled", matchIfMissing = true)
public class TradeRecoveryJob {

	private final TradeService trades;

	public TradeRecoveryJob(TradeService trades) {
		this.trades = trades;
	}

	@Scheduled(fixedDelayString = "${collectb.commerce.trade.recovery-interval:PT15S}")
	public void recover() {
		trades.recover();
	}
}
