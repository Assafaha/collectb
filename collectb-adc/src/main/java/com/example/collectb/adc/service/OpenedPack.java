package com.example.collectb.adc.service;

import java.util.List;
import java.util.UUID;

/** The cards of an opened pack. {@code openedNow} is false when the pack had been opened before. */
public record OpenedPack(UUID packId, boolean openedNow, List<Card> cards) {

	public record Card(int position, UUID adcId, UUID templateId, long serial) {
	}
}
