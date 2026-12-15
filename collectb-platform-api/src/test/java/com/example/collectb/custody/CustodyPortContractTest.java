package com.example.collectb.custody;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.security.PrivateKey;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.example.collectb.custody.model.CustodyWallet;
import com.example.collectb.custody.model.WalletStatus;
import com.example.collectb.custody.service.CustodyPort;

/** K-01: the custody port stays provider-neutral, and the wallet lifecycle is what D-05 says. */
class CustodyPortContractTest {

	private static final String OWN = "com.example.collectb.custody.";
	private static final List<String> FORBIDDEN_JAVA = List.of("java.security.", "java.net.", "java.io.", "java.nio.",
			"javax.", "jakarta.");

	/** Everything reachable from a type's public surface that is neither platform-owned nor plain Java. */
	static List<String> leaks(Class<?> root) {
		List<String> leaks = new ArrayList<>();
		Set<Class<?>> seen = new HashSet<>();
		Deque<Class<?>> queue = new ArrayDeque<>(List.of(root));
		while (!queue.isEmpty()) {
			Class<?> type = queue.poll();
			if (!seen.add(type)) {
				continue;
			}
			List<Type> used = new ArrayList<>();
			used.add(type.getGenericSuperclass());
			used.addAll(Arrays.asList(type.getGenericInterfaces()));
			for (RecordComponent component : type.getRecordComponents() == null ? new RecordComponent[0]
					: type.getRecordComponents()) {
				used.add(component.getGenericType());
			}
			for (Method method : type.getDeclaredMethods()) {
				if (java.lang.reflect.Modifier.isPrivate(method.getModifiers()) || method.isSynthetic()) {
					continue;
				}
				used.add(method.getGenericReturnType());
				used.addAll(Arrays.asList(method.getGenericParameterTypes()));
				used.addAll(Arrays.asList(method.getGenericExceptionTypes()));
			}
			for (Type t : used) {
				collect(t, type, leaks, queue);
			}
		}
		return leaks;
	}

	private static void collect(Type type, Class<?> owner, List<String> leaks, Deque<Class<?>> queue) {
		if (type == null) {
			return;
		}
		if (type instanceof Class<?> clazz) {
			if (clazz.isArray()) {
				collect(clazz.getComponentType(), owner, leaks, queue);
			}
			else if (clazz.getName().startsWith(OWN)) {
				queue.add(clazz);
			}
			else if (clazz.isPrimitive() || (clazz.getName().startsWith("java.")
					&& FORBIDDEN_JAVA.stream().noneMatch(clazz.getName()::startsWith))) {
				// plain Java value types are fine
			}
			else {
				leaks.add(owner.getSimpleName() + " exposes " + clazz.getName());
			}
		}
		else if (type instanceof ParameterizedType parameterized) {
			collect(parameterized.getRawType(), owner, leaks, queue);
			for (Type argument : parameterized.getActualTypeArguments()) {
				collect(argument, owner, leaks, queue);
			}
		}
		else if (type instanceof GenericArrayType array) {
			collect(array.getGenericComponentType(), owner, leaks, queue);
		}
		else if (type instanceof WildcardType wildcard) {
			for (Type bound : wildcard.getUpperBounds()) {
				collect(bound, owner, leaks, queue);
			}
		}
		else if (type instanceof TypeVariable<?> variable) {
			for (Type bound : variable.getBounds()) {
				collect(bound, owner, leaks, queue);
			}
		}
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
