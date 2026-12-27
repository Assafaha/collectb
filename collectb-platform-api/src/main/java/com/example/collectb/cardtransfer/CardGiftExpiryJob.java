package com.example.collectb.cardtransfer;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import com.example.collectb.adc.service.CardGiftService;

/** Closes offers whose time is up (TR-06). Always on: with sending switched off, a card on offer must still come free. */
@Configuration
@EnableScheduling
class CardGiftExpiryJob {

	private final CardGiftService gifts;

	CardGiftExpiryJob(CardGiftService gifts) {
		this.gifts = gifts;
	}

	@Scheduled(fixedDelayString = "${collectb.card-gift.expiry-interval:PT1M}",
			initialDelayString = "${collectb.card-gift.expiry-interval:PT1M}")
	void run() {
		gifts.expireDue(100);
	}
}
