package com.example.collectb.cardmetadata;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import com.example.collectb.adc.service.CardMetadataService;

/**
 * Writes the metadata file of every card that has none yet (CAT-09); on only with
 * {@code collectb.card-metadata.enabled=true}. Where it is off, the pack mint still writes the files of the pack it is about to mint itself, only later and in its own step. A card is minted only
 * after its file exists, so a deployment that sells packs must turn it on. A card still without a file after
 * {@code stuck-after-minutes} is logged once per run as {@code card_metadata_stuck}.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "collectb.card-metadata.enabled", havingValue = "true")
class CardMetadataJob {

	private static final Logger log = LoggerFactory.getLogger(CardMetadataJob.class);

	private final CardMetadataService metadata;
	private final int stuckAfterMinutes;

	CardMetadataJob(CardMetadataService metadata,
			@Value("${collectb.card-metadata.stuck-after-minutes:5}") int stuckAfterMinutes) {
		this.metadata = metadata;
		this.stuckAfterMinutes = stuckAfterMinutes;
	}

	@Scheduled(fixedDelayString = "${collectb.card-metadata.interval:PT3S}",
			initialDelayString = "${collectb.card-metadata.interval:PT3S}")
	void run() {
		metadata.generatePending(50);
		metadata.overdue(stuckAfterMinutes).forEach(adcId -> log.warn("card_metadata_stuck adc={}", adcId));
	}
}
