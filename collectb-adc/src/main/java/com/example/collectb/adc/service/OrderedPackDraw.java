package com.example.collectb.adc.service;

import java.util.List;

import org.springframework.stereotype.Component;

/**
 * PLACEHOLDER, NOT RANDOM: prefers templates in the order given. It lets the hold (PK-21) be built and tested on its
 * own. PK-22 replaces it with a cryptographically secure, recorded draw; checkout must not be exposed before that.
 */
@Component
public class OrderedPackDraw implements PackDraw {

	@Override
	public Ranking rank(List<DrawSlot> slots) {
		return new Ranking("ordered-placeholder-v0", new byte[0],
				slots.stream().map(slot -> List.copyOf(slot.templateIds())).toList());
	}
}
