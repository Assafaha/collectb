package com.example.collectb.outbox.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.example.collectb.outbox.service.OutboxPublisher;

/** Runs the publisher on a timer. Off in tests that drive {@link OutboxPublisher} themselves. */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "collectb.outbox.publisher.enabled", matchIfMissing = true)
public class OutboxPublisherJob {

	private static final Logger log = LoggerFactory.getLogger(OutboxPublisherJob.class);

	private final OutboxPublisher publisher;

	public OutboxPublisherJob(OutboxPublisher publisher) {
		this.publisher = publisher;
	}

	@Scheduled(fixedDelayString = "${collectb.outbox.publisher.poll-interval:PT1S}",
			initialDelayString = "${collectb.outbox.publisher.initial-delay:PT10S}")
	public void publish() {
		try {
			publisher.publishDue();
		}
		catch (RuntimeException ex) {
			log.error("Outbox publishing failed", ex);
		}
	}

	@Scheduled(fixedDelayString = "${collectb.outbox.purge-interval:PT1H}",
			initialDelayString = "${collectb.outbox.purge-initial-delay:PT5M}")
	public void purge() {
		try {
			int purged = publisher.purgePublished();
			if (purged > 0) {
				log.info("Purged {} published outbox events", purged);
			}
		}
		catch (RuntimeException ex) {
			log.error("Outbox purge failed", ex);
		}
	}
}
