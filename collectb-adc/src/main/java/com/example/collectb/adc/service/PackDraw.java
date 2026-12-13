package com.example.collectb.adc.service;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.Function;

/**
 * Decides which templates fill a pack: for every card a rarity, by the slot's odds, then a template of that rarity that
 * has not been used in this pack and still has a serial.
 */
public interface PackDraw {

	/** {@code weightBp}: the chance in basis points; a slot's options add up to 10000. */
	record Option(UUID rarityId, int weightBp) {
	}

	record DrawSlot(UUID packSlotId, int count, List<Option> options) {
	}

	/**
	 * Everything a draw depends on besides its seed and the serials: slots in order, the templates of each rarity, all
	 * sorted so that the same content always reads the same way.
	 */
	record Input(List<DrawSlot> slots, Map<UUID, List<UUID>> pools) {

		public static Input canonical(List<DrawSlot> slots, Map<UUID, List<UUID>> pools) {
			Comparator<UUID> byText = Comparator.comparing(UUID::toString);
			Map<UUID, List<UUID>> sorted = new LinkedHashMap<>();
			pools.keySet().stream().sorted(byText)
					.forEach(id -> sorted.put(id, pools.get(id).stream().sorted(byText).toList()));
			return new Input(slots.stream().map(slot -> new DrawSlot(slot.packSlotId(), slot.count(),
					slot.options().stream().sorted(Comparator.comparing(Option::rarityId, byText)).toList())).toList(),
					sorted);
		}
	}

	record Pick(UUID packSlotId, UUID templateId, long serial) {

		/** Redacted: pack contents are hidden. */
		@Override
		public String toString() {
			return "Pick[packSlotId=" + packSlotId + "]";
		}
	}

	/** {@code skipped}: templates chosen that had no serial to claim at that moment. */
	record Result(String algorithm, byte[] seed, List<Pick> picks, List<UUID> skipped) {

		/** Redacted: the seed and the picks give away the pack's contents. */
		@Override
		public String toString() {
			return "Result[algorithm=" + algorithm + "]";
		}
	}

	/**
	 * @param claim a serial of the template, or empty when it has none; asked at most once per template
	 * @throws PackSlotUnfillableException a rarity ran out; the odds are never redrawn to get around it
	 */
	Result draw(Input input, Function<UUID, OptionalLong> claim);
}
