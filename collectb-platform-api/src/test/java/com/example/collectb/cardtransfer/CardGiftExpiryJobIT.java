package com.example.collectb.cardtransfer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;

import com.example.collectb.PostgresTestcontainerConfiguration;

/** With sending switched off, an offer still ends in time, so no card stays reserved for ever. */
@SpringBootTest(properties = "collectb.card-transfer.enabled=false")
@Import(PostgresTestcontainerConfiguration.class)
class CardGiftExpiryJobIT {

	@Autowired
	private ApplicationContext context;

	@Test
	void offersStillExpireWhenSendingIsOff() {
		assertThat(context.getBeansOfType(CardTransferJob.class)).isEmpty();
		assertThat(context.getBeansOfType(CardGiftExpiryJob.class)).hasSize(1);
	}
}
