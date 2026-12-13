package com.example.collectb.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.example.collectb.outbox.model.EventType;

/** E-01: event types carry a well-formed name and a version. */
class EventTypeTest {

	@Test
	void acceptsADottedLowerCaseNameWithAVersion() {
		assertThat(new EventType("pack.purchase-confirmed", 2).version()).isEqualTo(2);
	}

	@Test
	void rejectsOtherNamesAndVersions() {
		for (String name : Arrays.asList(null, "", "pack", "Pack.sold", "pack.", ".sold", "pack sold.x",
				"a." + "b".repeat(100))) {
			assertThatThrownBy(() -> new EventType(name, 1)).as(name).isInstanceOf(IllegalArgumentException.class);
		}
		for (int version : List.of(0, -1)) {
			assertThatThrownBy(() -> new EventType("pack.sold", version)).isInstanceOf(IllegalArgumentException.class);
		}
	}
}
