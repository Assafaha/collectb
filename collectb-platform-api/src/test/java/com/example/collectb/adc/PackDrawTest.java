package com.example.collectb.adc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.example.collectb.adc.service.PackDraw.DrawSlot;
import com.example.collectb.adc.service.PackDraw.Input;
import com.example.collectb.adc.service.PackDraw.Option;
import com.example.collectb.adc.service.PackDraw.Pick;
import com.example.collectb.adc.service.PackSlotUnfillableException;
import com.example.collectb.adc.service.SecurePackDraw;

import tools.jackson.databind.json.JsonMapper;

/** PK-22 and PK-25: the draw is reproducible from its seed, follows the odds, and never repeats a template. */
class PackDrawTest {

	private final SecurePackDraw draw = new SecurePackDraw();
	private static final UUID COMMON = id(201);
	private static final UUID RARE = id(202);
	private static final UUID SECRET = id(203);
	private static final Function<UUID, OptionalLong> IN_STOCK = t -> OptionalLong.of(1);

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

	private static DrawSlot slot(int number, int cards, Option... options) {
		return new DrawSlot(id(number), cards, List.of(options));
	}

	private static Input input(List<DrawSlot> slots) {
		return Input.canonical(slots, Map.of(COMMON, ids(1, 10), RARE, ids(11, 15), SECRET, ids(21, 23)));
	}

	private static final Input KNOWN = input(List.of(slot(100, 4, new Option(COMMON, 10_000)),
			slot(101, 3, new Option(COMMON, 2_000), new Option(RARE, 7_000), new Option(SECRET, 1_000))));

	private List<UUID> templates(Input input, byte[] seed, Function<UUID, OptionalLong> claim) {
		return draw.draw(input, seed, claim).picks().stream().map(Pick::templateId).toList();
	}

	/** Computed independently of this code; a change here means stored draws can no longer be checked. */
	@Test
	void theAlgorithmIsPinned() {
		assertThat(templates(KNOWN, seed(42), IN_STOCK)).isEqualTo(
				List.of(id(10), id(3), id(7), id(2), id(15), id(12), id(13)));
		assertThat(templates(KNOWN, seed(7), t -> Set.of(id(4), id(12)).contains(t) ? OptionalLong.empty()
				: OptionalLong.of(1))).isEqualTo(List.of(id(8), id(3), id(5), id(7), id(13), id(15), id(11)));
	}

	/** The stored form of the input is read back to the same input, whatever order it was written in. */
	@Test
	void theInputHasOneCanonicalForm() {
		var json = JsonMapper.builder().build();
		Map<UUID, List<UUID>> reversed = new LinkedHashMap<>();
		reversed.put(SECRET, ids(21, 23).reversed());
		reversed.put(RARE, ids(11, 15));
		reversed.put(COMMON, ids(1, 10).reversed());
		Input shuffled = Input.canonical(List.of(KNOWN.slots().get(0),
				slot(101, 3, new Option(SECRET, 1_000), new Option(COMMON, 2_000), new Option(RARE, 7_000))), reversed);

		assertThat(json.writeValueAsString(shuffled)).isEqualTo(json.writeValueAsString(KNOWN));
		assertThat(json.readValue(json.writeValueAsString(KNOWN), Input.class)).isEqualTo(KNOWN);
	}

	@Test
	void everyDrawTakesAFreshSeed() {
		var one = draw.draw(KNOWN, IN_STOCK);
		var two = draw.draw(KNOWN, IN_STOCK);

		assertThat(one.seed()).hasSize(SecurePackDraw.SEED_BYTES).isNotEqualTo(two.seed());
		assertThat(one.algorithm()).isEqualTo(SecurePackDraw.ALGORITHM);
		assertThatThrownBy(() -> draw.draw(KNOWN, new byte[16], IN_STOCK)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void raritiesFollowTheOddsAndTemplatesOfARarityAreEquallyLikely() {
		Input input = input(List.of(slot(100, 1, new Option(COMMON, 7_000), new Option(RARE, 2_000),
				new Option(SECRET, 1_000))));
		Map<UUID, Integer> seen = new HashMap<>();

		for (int n = 0; n < 60_000; n++) {
			seen.merge(templates(input, seed(n), IN_STOCK).getFirst(), 1, Integer::sum);
		}

		// the seeds are fixed, so this cannot flake
		assertThat(ids(1, 10)).allSatisfy(t -> assertThat(seen.get(t)).isBetween(4_000, 4_400));
		assertThat(ids(11, 15)).allSatisfy(t -> assertThat(seen.get(t)).isBetween(2_200, 2_600));
		assertThat(ids(21, 23)).allSatisfy(t -> assertThat(seen.get(t)).isBetween(1_800, 2_200));
	}

	@Test
	void noTemplateRepeatsAcrossSlotsSharingARarityAndSoldOutOnesAreSkipped() {
		Input input = input(List.of(slot(100, 5, new Option(COMMON, 10_000)),
				slot(101, 4, new Option(COMMON, 6_000), new Option(RARE, 4_000))));
		for (int n = 0; n < 500; n++) {
			var result = draw.draw(input, seed(n),
					t -> t.equals(id(1)) ? OptionalLong.empty() : OptionalLong.of(1));

			assertThat(result.picks()).extracting(Pick::templateId).doesNotHaveDuplicates().doesNotContain(id(1));
			assertThat(result.picks()).hasSize(9);
			assertThat(result.picks()).filteredOn(p -> p.packSlotId().equals(id(100))).hasSize(5)
					.allMatch(p -> ids(1, 10).contains(p.templateId()));
			assertThat(result.skipped()).isSubsetOf(id(1));
		}
	}

	@Test
	void aRarityThatRunsOutFailsTheDrawInsteadOfChangingTheOdds() {
		Input input = input(List.of(slot(100, 4, new Option(SECRET, 10_000))));

		assertThatThrownBy(() -> draw.draw(input, seed(1), IN_STOCK)).isInstanceOf(PackSlotUnfillableException.class);
	}
}
