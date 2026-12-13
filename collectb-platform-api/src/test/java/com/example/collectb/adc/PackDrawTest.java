package com.example.collectb.adc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Random;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.example.collectb.adc.service.PackDraw.DrawSlot;
import com.example.collectb.adc.service.PackSelection;
import com.example.collectb.adc.service.PackSlotUnfillableException;
import com.example.collectb.adc.service.SecurePackDraw;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** PK-22: the draw is reproducible from its seed, fair, and never puts a template in a pack twice. */
class PackDrawTest {

	private final SecurePackDraw draw = new SecurePackDraw();

	private static UUID id(int n) {
		return new UUID(0, n);
	}

	private static byte[] seed(int n) {
		return ByteBuffer.allocate(SecurePackDraw.SEED_BYTES).putInt(n).array();
	}

	private static List<UUID> ids(int from, int to) {
		List<UUID> ids = new ArrayList<>();
		for (int i = from; i <= to; i++) {
			ids.add(id(i));
		}
		return ids;
	}

	private static final List<Integer> KNOWN_FIRST = List.of(1, 5, 7, 3, 8, 4, 9, 2, 6, 10);
	private static final List<Integer> KNOWN_SECOND = List.of(11, 13, 12);

	/** Computed independently of this code; a change here means stored draws can no longer be checked. */
	@Test
	void theAlgorithmIsPinned() {
		var slots = List.of(new DrawSlot(id(100), 2, ids(1, 10)), new DrawSlot(id(101), 1, ids(11, 13)));

		var ranking = draw.rank(slots, seed(42));

		assertThat(ranking.candidates()).containsExactly(
				KNOWN_FIRST.stream().map(PackDrawTest::id).toList(),
				KNOWN_SECOND.stream().map(PackDrawTest::id).toList());
		assertThat(draw.rank(slots, seed(42)).candidates()).isEqualTo(ranking.candidates());
	}

	/** A stored record as it is today, with the contents computed independently: old records must stay checkable. */
	@Test
	void aStoredRecordReplaysToTheSameContents() {
		String input = """
				[{"packSlotId":"00000000-0000-0000-0000-000000000064","count":3,"templateIds":["00000000-0000-0000-0000-000000000001","00000000-0000-0000-0000-000000000002","00000000-0000-0000-0000-000000000003","00000000-0000-0000-0000-000000000004","00000000-0000-0000-0000-000000000005","00000000-0000-0000-0000-000000000006"]},{"packSlotId":"00000000-0000-0000-0000-000000000065","count":2,"templateIds":["00000000-0000-0000-0000-00000000000b","00000000-0000-0000-0000-00000000000c","00000000-0000-0000-0000-00000000000d","00000000-0000-0000-0000-00000000000e"]}]""";
		List<UUID> skipped = List.of(id(4), id(12));
		List<DrawSlot> slots = JsonMapper.builder().build().readValue(input, new TypeReference<List<DrawSlot>>() {
		});

		var picks = PackSelection.select(slots, draw.rank(slots, seed(7)).candidates(),
				t -> skipped.contains(t) ? OptionalLong.empty() : OptionalLong.of(1));

		assertThat(picks).extracting(PackSelection.Pick::templateId)
				.containsExactly(id(3), id(5), id(1), id(11), id(13));
	}

	@Test
	void everyDrawTakesAFreshSeed() {
		var slots = List.of(new DrawSlot(id(100), 3, ids(1, 30)));

		var one = draw.rank(slots);
		var two = draw.rank(slots);

		assertThat(one.seed()).hasSize(SecurePackDraw.SEED_BYTES).isNotEqualTo(two.seed());
		assertThat(one.candidates()).isNotEqualTo(two.candidates());
		assertThatThrownBy(() -> draw.rank(slots, new byte[16])).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void everyTemplateIsEquallyLikelyToComeFirst() {
		var slots = List.of(new DrawSlot(id(100), 1, ids(1, 5)));
		Map<UUID, Integer> first = new HashMap<>();

		for (int n = 0; n < 50_000; n++) {
			first.merge(draw.rank(slots, seed(n)).candidates().getFirst().getFirst(), 1, Integer::sum);
		}

		// 10,000 expected each; the seeds are fixed, so this cannot flake
		assertThat(first).hasSize(5).allSatisfy((template, count) -> assertThat(count).isBetween(9_700, 10_300));
	}

	@Test
	void slotCountsAreMetWithoutDuplicatesWhateverThePoolsAndStock() {
		Random random = new Random(7);
		int filled = 0;
		for (int round = 0; round < 2_000; round++) {
			List<DrawSlot> slots = new ArrayList<>();
			for (int s = 0; s < 1 + random.nextInt(4); s++) {
				List<UUID> pool = new ArrayList<>(ids(1, 20));
				Collections.shuffle(pool, random);
				pool = pool.subList(0, 1 + random.nextInt(10));
				slots.add(new DrawSlot(id(100 + s), 1 + random.nextInt(pool.size()), List.copyOf(pool)));
			}
			List<UUID> soldOut = ids(1, 20).stream().filter(t -> random.nextInt(10) == 0).toList();
			var candidates = draw.rank(slots, seed(round)).candidates();
			List<PackSelection.Pick> picks;
			try {
				picks = PackSelection.select(slots, candidates,
						t -> soldOut.contains(t) ? OptionalLong.empty() : OptionalLong.of(1));
			}
			catch (PackSlotUnfillableException ex) {
				continue;
			}
			filled++;
			assertThat(picks).extracting(PackSelection.Pick::templateId).doesNotHaveDuplicates()
					.noneMatch(soldOut::contains);
			for (DrawSlot slot : slots) {
				assertThat(picks).filteredOn(p -> p.packSlotId().equals(slot.packSlotId())).hasSize(slot.count())
						.allMatch(p -> slot.templateIds().contains(p.templateId()));
			}
		}
		assertThat(filled).isGreaterThan(500);
	}
}
