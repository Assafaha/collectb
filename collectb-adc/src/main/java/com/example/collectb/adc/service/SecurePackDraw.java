package com.example.collectb.adc.service;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.Function;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

/**
 * The pack draw (PK-22, odds added by PK-25), decided by a 32-byte seed from {@link SecureRandom}. It is a pure function
 * of the seed, the input and which templates had a serial, so a stored draw can be checked later.
 *
 * <p>Each slot reads its own stream of unsigned 32-bit numbers, from the blocks
 * {@code HMAC-SHA256(seed, "collectb-pack-draw-v2" || slot index || block number)}, rejecting the ones that would bias
 * the result. Per card: a number below 10000 picks the rarity by cumulative weight, in the order of the input; then a
 * number below what is left of that rarity picks a template, which is removed (the last one takes its place). One list
 * per rarity is shared by the whole pack, so no template appears twice. A template without a serial is skipped and
 * another of the same rarity drawn. Changing any of this needs a new algorithm name, so old records stay checkable.
 */
@Component
public class SecurePackDraw implements PackDraw {

	public static final String ALGORITHM = "hmac-sha256-weighted-v2";
	public static final int SEED_BYTES = 32;

	private static final int FULL_WEIGHT = 10_000;
	private static final byte[] DOMAIN = "collectb-pack-draw-v2".getBytes(StandardCharsets.US_ASCII);

	private final SecureRandom random = new SecureRandom();

	@Override
	public Result draw(Input input, Function<UUID, OptionalLong> claim) {
		byte[] seed = new byte[SEED_BYTES];
		random.nextBytes(seed);
		return draw(input, seed, claim);
	}

	/** For checking a stored draw: {@code claim} answers empty for the skipped templates. */
	public Result draw(Input input, byte[] seed, Function<UUID, OptionalLong> claim) {
		if (seed.length != SEED_BYTES) {
			throw new IllegalArgumentException("seed must be " + SEED_BYTES + " bytes");
		}
		Map<UUID, List<UUID>> remaining = new HashMap<>();
		input.pools().forEach((rarityId, ids) -> remaining.put(rarityId, new ArrayList<>(ids)));
		List<Pick> picks = new ArrayList<>();
		List<UUID> skipped = new ArrayList<>();
		for (int i = 0; i < input.slots().size(); i++) {
			DrawSlot slot = input.slots().get(i);
			Numbers numbers = new Numbers(seed, i);
			for (int card = 0; card < slot.count(); card++) {
				List<UUID> pool = remaining.getOrDefault(rarity(slot, numbers.below(FULL_WEIGHT)), List.of());
				picks.add(take(slot.packSlotId(), pool, numbers, claim, skipped));
			}
		}
		return new Result(ALGORITHM, seed.clone(), List.copyOf(picks), List.copyOf(skipped));
	}

	private static UUID rarity(DrawSlot slot, int roll) {
		int upTo = 0;
		for (Option option : slot.options()) {
			upTo += option.weightBp();
			if (roll < upTo) {
				return option.rarityId();
			}
		}
		throw new IllegalStateException("The odds of a slot do not add up to 100%");
	}

	private static Pick take(UUID packSlotId, List<UUID> pool, Numbers numbers, Function<UUID, OptionalLong> claim,
			List<UUID> skipped) {
		while (!pool.isEmpty()) {
			int index = numbers.below(pool.size());
			UUID templateId = pool.get(index);
			UUID last = pool.removeLast();
			if (index < pool.size()) {
				pool.set(index, last);
			}
			OptionalLong serial = claim.apply(templateId);
			if (serial.isPresent()) {
				return new Pick(packSlotId, templateId, serial.getAsLong());
			}
			skipped.add(templateId);
		}
		throw new PackSlotUnfillableException();
	}

	private static final class Numbers {

		private final Mac mac;
		private final int slot;
		private ByteBuffer block = ByteBuffer.allocate(0);
		private int blockNumber;

		private Numbers(byte[] seed, int slot) {
			this.slot = slot;
			try {
				mac = Mac.getInstance("HmacSHA256");
				mac.init(new SecretKeySpec(seed, "HmacSHA256"));
			}
			catch (GeneralSecurityException ex) {
				throw new IllegalStateException("HmacSHA256 is not available", ex);
			}
		}

		/** Uniform in [0, bound). */
		private int below(int bound) {
			long range = 1L << 32;
			long limit = range - range % bound;
			long next;
			do {
				if (!block.hasRemaining()) {
					mac.update(DOMAIN);
					mac.update(ByteBuffer.allocate(8).putInt(slot).putInt(blockNumber++).array());
					block = ByteBuffer.wrap(mac.doFinal());
				}
				next = Integer.toUnsignedLong(block.getInt());
			}
			while (next >= limit);
			return (int) (next % bound);
		}
	}
}
