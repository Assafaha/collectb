package com.example.collectb.custody;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.security.PrivateKey;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.example.collectb.custody.model.CustodyWallet;
import com.example.collectb.custody.model.WalletStatus;
import com.example.collectb.custody.service.CustodyPort;
import com.example.collectb.support.PortLeakDetector;

/** K-01: the custody port stays provider-neutral, and the wallet lifecycle is what D-05 says. */
class CustodyPortContractTest {

	private static final String OWN = "com.example.collectb.custody.";

	static List<String> leaks(Class<?> root) {
		return PortLeakDetector.leaks(root, OWN);
	}

	/** A port that would leak a key type, to prove the detector sees it. */
	@SuppressWarnings("unused")
	interface LeakyPort {
		Optional<PrivateKey> key(UUID walletId);
	}

	@Test
	void noProviderTypeIsReachableFromTheCustodyPort() {
		assertThat(leaks(CustodyPort.class)).isEmpty();
	}

	@Test
	void theDetectorSeesAKeyTypeEvenThoughItIsPlainJava() {
		assertThat(leaks(LeakyPort.class)).anyMatch(leak -> leak.contains("java.security.PrivateKey"));
	}

	@Test
	void everyChangingOperationHasTheExpectedShapeEndingInTheIdempotencyKey() {
		assertThat(shape("resolveOrCreateWallet")).containsExactly(List.of(UUID.class, String.class));
		assertThat(shape("suspend")).containsExactly(List.of(UUID.class, String.class, String.class));
		assertThat(shape("reinstate")).containsExactly(List.of(UUID.class, String.class));
		assertThat(shape("beginRecovery")).containsExactly(List.of(UUID.class, String.class));
		assertThat(shape("completeRecovery")).containsExactly(List.of(UUID.class, String.class));
		assertThat(shape("closeWallet")).containsExactly(List.of(UUID.class, String.class, String.class));
		long changing = Arrays.stream(CustodyPort.class.getDeclaredMethods())
				.filter(method -> !method.getName().startsWith("find")).count();
		assertThat(changing).isEqualTo(6);
	}

	private static List<List<Class<?>>> shape(String name) {
		return Arrays.stream(CustodyPort.class.getDeclaredMethods()).filter(method -> method.getName().equals(name))
				.map(method -> Arrays.<Class<?>>asList(method.getParameterTypes())).toList();
	}

	@Test
	void theWalletIsAPlainReferenceWithNoProviderFields() {
		assertThat(CustodyWallet.class.getRecordComponents()).extracting(RecordComponent::getName)
				.containsExactly("walletId", "collectorId", "status");
		UUID id = UUID.randomUUID();
		assertThatThrownBy(() -> new CustodyWallet(null, id, WalletStatus.ACTIVE))
				.isInstanceOf(NullPointerException.class);
		assertThatThrownBy(() -> new CustodyWallet(id, null, WalletStatus.ACTIVE))
				.isInstanceOf(NullPointerException.class);
		assertThatThrownBy(() -> new CustodyWallet(id, id, null)).isInstanceOf(NullPointerException.class);
	}

	@Test
	void theWalletLifecycleFollowsD05() {
		assertThat(WalletStatus.CREATED.allowedNext()).containsExactlyInAnyOrder(WalletStatus.ACTIVE,
				WalletStatus.SUSPENDED, WalletStatus.CLOSED);
		assertThat(WalletStatus.ACTIVE.allowedNext()).containsExactlyInAnyOrder(WalletStatus.SUSPENDED,
				WalletStatus.CLOSED);
		assertThat(WalletStatus.SUSPENDED.allowedNext()).containsExactlyInAnyOrder(WalletStatus.ACTIVE,
				WalletStatus.RECOVERY_PENDING, WalletStatus.CLOSED);
		assertThat(WalletStatus.RECOVERY_PENDING.allowedNext()).containsExactlyInAnyOrder(WalletStatus.ACTIVE,
				WalletStatus.SUSPENDED, WalletStatus.CLOSED);
		assertThat(WalletStatus.CLOSED.allowedNext()).isEmpty();
		assertThat(EnumSet.allOf(WalletStatus.class)).filteredOn(WalletStatus::isUsable)
				.containsExactly(WalletStatus.ACTIVE);
		assertThat(WalletStatus.values()).extracting(Enum::name).containsExactly("CREATED", "ACTIVE", "SUSPENDED",
				"RECOVERY_PENDING", "CLOSED");
		for (WalletStatus status : WalletStatus.values()) {
			assertThat(status.canMoveTo(status)).as(status + " to itself").isFalse();
			if (status != WalletStatus.CLOSED) {
				assertThat(status.canMoveTo(WalletStatus.CLOSED)).as(status + " can be closed").isTrue();
			}
		}
	}
}
