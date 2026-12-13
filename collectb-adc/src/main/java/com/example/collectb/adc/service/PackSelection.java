package com.example.collectb.adc.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Turns a ranking into pack contents. The hold and the check of a stored draw both go through here, so they cannot
 * disagree.
 *
 * <p>This walk and the stored form of its input are part of the draw algorithm: changing either needs a new algorithm
 * name, like the shuffle, or old records can no longer be checked. A template is recorded as skipped when it had no
 * serial to claim at that moment, which includes serials locked by another hold that may later roll back.
 */
public final class PackSelection {

	public record Pick(UUID packSlotId, UUID templateId, long serial) {

		/** Redacted: pack contents are hidden. */
		@Override
		public String toString() {
			return "Pick[packSlotId=" + packSlotId + "]";
		}
	}

	private PackSelection() {
	}

	/**
	 * Takes, slot by slot, the first templates of the ranking that give a serial. A template is used at most once in a
	 * pack.
	 *
	 * @param claim a serial of the template, or empty when it has none; asked at most once per template
	 * @throws PackSlotUnfillableException a slot has too few templates with a serial
	 */
	public static List<Pick> select(List<PackDraw.DrawSlot> slots, List<List<UUID>> candidates,
			Function<UUID, OptionalLong> claim) {
		List<Pick> picks = new ArrayList<>();
		Set<UUID> used = new HashSet<>();
		for (int i = 0; i < slots.size(); i++) {
			PackDraw.DrawSlot slot = slots.get(i);
			int taken = 0;
			for (UUID templateId : candidates.get(i)) {
				if (taken == slot.count()) {
					break;
				}
				if (!used.add(templateId)) {
					continue;
				}
				OptionalLong serial = claim.apply(templateId);
				if (serial.isPresent()) {
					picks.add(new Pick(slot.packSlotId(), templateId, serial.getAsLong()));
					taken++;
				}
			}
			if (taken < slot.count()) {
				throw new PackSlotUnfillableException();
			}
		}
		return picks;
	}
}
