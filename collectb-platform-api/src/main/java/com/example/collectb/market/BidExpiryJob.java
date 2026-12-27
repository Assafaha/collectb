package com.example.collectb.market;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import com.example.collectb.market.service.BidService;

/** Closes bids whose time is up, and their answers (TR-09). A bid past its time counts as expired even before this runs. */
@Configuration
@EnableScheduling
class BidExpiryJob {

	private final BidService bids;

	BidExpiryJob(BidService bids) {
		this.bids = bids;
	}

	@Scheduled(fixedDelayString = "${collectb.market.expiry-interval:PT1M}",
			initialDelayString = "${collectb.market.expiry-interval:PT1M}")
	void run() {
		bids.expireDue(100);
	}
}
