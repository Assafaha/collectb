package com.example.collectb.custody;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.collectb.PostgresTestcontainerConfiguration;
import com.example.collectb.custody.model.WalletStatus;

/** K-02: the custody tables, their constraints, and the promise that they cannot hold key material. */
@SpringBootTest(properties = "collectb.commerce.hold.sweep-enabled=false")
@Import(PostgresTestcontainerConfiguration.class)
class CustodySchemaIT {

	private static final String ADDRESS = "0x" + "ab".repeat(20);

	@Autowired
	private JdbcTemplate jdbc;

	private UUID userId;
	private UUID collectorId;

	@BeforeEach
	void collector() {
		userId = UUID.randomUUID();
		collectorId = UUID.randomUUID();
		jdbc.update("INSERT INTO platform_user (user_id, email, display_name) VALUES (?, ?, 'Custody')", userId,
				"custody-" + userId + "@example.test");
		jdbc.update("INSERT INTO collector (collector_id, user_id, display_name) VALUES (?, ?, 'Custody')", collectorId,
				userId);
	}

	@AfterEach
	void cleanUp() {
		jdbc.update("DELETE FROM custodial_wallet WHERE custody_account_id IN "
				+ "(SELECT custody_account_id FROM custody_account WHERE collector_id = ?)", collectorId);
		jdbc.update("DELETE FROM custody_account WHERE collector_id = ?", collectorId);
		jdbc.update("DELETE FROM collector WHERE collector_id = ?", collectorId);
		jdbc.update("DELETE FROM platform_user WHERE user_id = ?", userId);
	}

	private UUID account(UUID forCollector) {
		return jdbc.queryForObject("INSERT INTO custody_account (collector_id, provider) VALUES (?, 'sandbox') "
				+ "RETURNING custody_account_id", UUID.class, forCollector);
	}

	private void wallet(UUID account, String status, String ref, String address) {
		jdbc.update("INSERT INTO custodial_wallet (custody_account_id, wallet_status, provider_wallet_ref, "
				+ "wallet_address) VALUES (?, ?, ?, ?)", account, status, ref, address);
	}

	@Test
	void statusConstraintAcceptsExactlyTheWalletStatuses() {
		UUID account = account(collectorId);
		for (WalletStatus status : WalletStatus.values()) {
			// one open wallet per account, so close the previous one first
			jdbc.update("UPDATE custodial_wallet SET wallet_status = 'CLOSED' WHERE custody_account_id = ?", account);
			String ref = "ref-" + UUID.randomUUID();
			boolean confirmed = status != WalletStatus.CREATED && status != WalletStatus.CLOSED;
			wallet(account, status.name(), confirmed ? ref : null, confirmed ? address() : null);
		}
		assertThatThrownBy(() -> wallet(account, "BOGUS", null, null)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> wallet(account, "active", null, null)).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void aCollectorHasOneCustodyAccount() {
		account(collectorId);
		assertThatThrownBy(() -> account(collectorId)).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void anAccountNeedsARealCollector() {
		assertThatThrownBy(() -> account(UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void anAccountHasAtMostOneWalletThatIsNotClosed() {
		UUID account = account(collectorId);
		wallet(account, "CREATED", null, null);
		assertThatThrownBy(() -> wallet(account, "CREATED", null, null))
				.isInstanceOf(DataIntegrityViolationException.class);
		jdbc.update("UPDATE custodial_wallet SET wallet_status = 'CLOSED' WHERE custody_account_id = ?", account);
		wallet(account, "CREATED", null, null); // a closed wallet is replaced by a new one
		assertThat(jdbc.queryForObject("SELECT count(*) FROM custodial_wallet WHERE custody_account_id = ?",
				Integer.class, account)).isEqualTo(2);
	}

	@Test
	void aWalletBeyondCreatedNeedsItsProviderReferenceAndAddress() {
		UUID account = account(collectorId);
		assertThatThrownBy(() -> wallet(account, "ACTIVE", null, null))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> wallet(account, "ACTIVE", "ref-1", null))
				.isInstanceOf(DataIntegrityViolationException.class);
		wallet(account, "ACTIVE", "ref-" + UUID.randomUUID(), address());
	}

	@Test
	void addressAndProviderReferenceAreNeverShared() {
		UUID other = UUID.randomUUID();
		UUID otherUser = UUID.randomUUID();
		jdbc.update("INSERT INTO platform_user (user_id, email, display_name) VALUES (?, ?, 'Other')", otherUser,
				"custody-" + otherUser + "@example.test");
		jdbc.update("INSERT INTO collector (collector_id, user_id, display_name) VALUES (?, ?, 'Other')", other,
				otherUser);
		try {
			UUID first = account(collectorId);
			UUID second = account(other);
			String address = address();
			wallet(first, "ACTIVE", "ref-a", address);
			assertThatThrownBy(() -> wallet(second, "ACTIVE", "ref-b", address.toUpperCase(Locale.ROOT).replace("0X", "0x")))
					.isInstanceOf(DataIntegrityViolationException.class);
			assertThatThrownBy(() -> wallet(second, "ACTIVE", "ref-a", address()))
					.isInstanceOf(DataIntegrityViolationException.class);
		}
		finally {
			jdbc.update("DELETE FROM custodial_wallet WHERE custody_account_id IN "
					+ "(SELECT custody_account_id FROM custody_account WHERE collector_id = ?)", other);
			jdbc.update("DELETE FROM custody_account WHERE collector_id = ?", other);
			jdbc.update("DELETE FROM collector WHERE collector_id = ?", other);
			jdbc.update("DELETE FROM platform_user WHERE user_id = ?", otherUser);
		}
	}

	@Test
	void addressMustLookLikeAPublicAddress() {
		UUID account = account(collectorId);
		// a 64-hex string is the shape of a private key, not of an address
		assertThatThrownBy(() -> wallet(account, "CREATED", null, "0x" + "ab".repeat(32)))
				.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> wallet(account, "CREATED", null, "not-an-address"))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void noColumnCanCarryKeyMaterial() {
		List<String> columns = jdbc.queryForList("SELECT table_name || '.' || column_name FROM information_schema.columns "
				+ "WHERE table_schema = current_schema() AND table_name IN ('custody_account', 'custodial_wallet')",
				String.class);
		assertThat(columns).hasSize(15);
		assertThat(columns).noneMatch(c -> c.toLowerCase(Locale.ROOT)
				.matches(".*(secret|private|seed|mnemonic|passphrase|password|credential|share|signing|key).*"));
	}

	private static String address() {
		return "0x" + UUID.randomUUID().toString().replace("-", "") + "00000000";
	}
}
