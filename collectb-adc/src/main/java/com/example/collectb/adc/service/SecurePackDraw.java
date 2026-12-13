package com.example.collectb.adc.service;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

/**
 * The pack draw (PK-22): each slot's pool is put into a uniformly random order, decided by a 32-byte seed from
 * {@link SecureRandom}. The order is a pure function of the seed and the input, so a stored draw can be checked later.
 *
 * <p>Per slot, a Fisher-Yates shuffle reads unsigned 32-bit numbers from the blocks
 * {@code HMAC-SHA256(seed, "collectb-pack-draw-v1" || slot index || block number)}, rejecting the ones that would bias
 * the result. Changing any of this needs a new algorithm name, so old records stay checkable.
 */
@Component
public class SecurePackDraw implements PackDraw {

	public static final String ALGORITHM = "hmac-sha256-fisher-yates-v1";
	public static final int SEED_BYTES = 32;

	private static final byte[] DOMAIN = "collectb-pack-draw-v1".getBytes(StandardCharsets.US_ASCII);

	private final SecureRandom random = new SecureRandom();

	@Override
	public Ranking rank(List<DrawSlot> slots) {
		byte[] seed = new byte[SEED_BYTES];
		random.nextBytes(seed);
		return rank(slots, seed);
	}

	/** The same seed and slots always give the same ranking. */
	public Ranking rank(List<DrawSlot> slots, byte[] seed) {
		if (seed.length != SEED_BYTES) {
			throw new IllegalArgumentException("seed must be " + SEED_BYTES + " bytes");
		}
		List<List<UUID>> candidates = new ArrayList<>(slots.size());
		for (int slot = 0; slot < slots.size(); slot++) {
			List<UUID> pool = new ArrayList<>(slots.get(slot).templateIds());
			Numbers numbers = new Numbers(seed, slot);
			for (int i = pool.size() - 1; i > 0; i--) {
				Collections.swap(pool, i, numbers.below(i + 1));
			}
			candidates.add(List.copyOf(pool));
		}
		return new Ranking(ALGORITHM, seed.clone(), List.copyOf(candidates));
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
