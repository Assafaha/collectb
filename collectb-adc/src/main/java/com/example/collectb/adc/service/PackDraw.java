package com.example.collectb.adc.service;

import java.util.List;
import java.util.UUID;

/**
 * Decides which templates fill a pack. It returns every template of each slot's pool in order of preference; the hold
 * takes the first ones that still have a serial, so the outcome is a function of the ranking and of what was sold out.
 */
public interface PackDraw {

	record DrawSlot(UUID packSlotId, int count, List<UUID> templateIds) {
	}

	/** `candidates` has one full ordering of the pool per slot, in the order of the slots given. */
	record Ranking(String algorithm, byte[] seed, List<List<UUID>> candidates) {

		/** Redacted: the seed and the order give away the pack's contents. */
		@Override
		public String toString() {
			return "Ranking[algorithm=" + algorithm + "]";
		}
	}

	Ranking rank(List<DrawSlot> slots);
}
