package com.example.collectb.collector;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.example.collectb.collector.model.CollectorAccountStatus;
import com.example.collectb.identity.model.AccountStatus;

/** COL-01 mapping: ACTIVE -> ACTIVE, DELETED -> CLOSED, every other Identity status -> SUSPENDED. */
class CollectorAccountStatusAdapterTest {

	@Test
	void mapsEveryIdentityStatus() {
		assertThat(CollectorAccountStatusAdapter.map(AccountStatus.ACTIVE)).isEqualTo(CollectorAccountStatus.ACTIVE);
		assertThat(CollectorAccountStatusAdapter.map(AccountStatus.DELETED)).isEqualTo(CollectorAccountStatus.CLOSED);
		for (AccountStatus other : new AccountStatus[] { AccountStatus.PENDING_VERIFICATION, AccountStatus.LOCKED,
				AccountStatus.DISABLED, AccountStatus.SUSPENDED }) {
			assertThat(CollectorAccountStatusAdapter.map(other)).as(other.name())
					.isEqualTo(CollectorAccountStatus.SUSPENDED);
		}
	}
}
