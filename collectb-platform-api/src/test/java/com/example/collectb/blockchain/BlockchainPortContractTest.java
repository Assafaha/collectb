package com.example.collectb.blockchain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.example.collectb.blockchain.model.ChainEventPage;
import com.example.collectb.blockchain.model.ChainEventState;
import com.example.collectb.blockchain.model.ChainEventType;
import com.example.collectb.blockchain.model.MintBatch;
import com.example.collectb.blockchain.model.MintBatchView;
import com.example.collectb.blockchain.model.MintFailure;
import com.example.collectb.blockchain.model.MintItem;
import com.example.collectb.blockchain.model.MintState;
import com.example.collectb.blockchain.model.MintView;
import com.example.collectb.blockchain.model.ObservedChainEvent;
import com.example.collectb.blockchain.model.ProofHash;
import com.example.collectb.blockchain.model.TokenRef;
import com.example.collectb.blockchain.model.TransactionHash;
import com.example.collectb.blockchain.model.WalletAddress;
import com.example.collectb.blockchain.service.BlockchainException;
import com.example.collectb.blockchain.service.BlockchainPort;
import com.example.collectb.blockchain.service.BlockchainUnavailableException;
import com.example.collectb.blockchain.service.IdempotencyConflictException;
import com.example.collectb.support.PortLeakDetector;

/** B-01: the blockchain port stays provider-neutral, and its value types and mint lifecycle are what D-03/D-04 say. */
class BlockchainPortContractTest {

	private static final String OWN = "com.example.collectb.blockchain.";
	private static final String ADDRESS = "0x" + "ab".repeat(20);
	private static final String HASH = "cd".repeat(32);
	private static final TransactionHash TX = new TransactionHash("0x" + "ef".repeat(32));
	private static final TokenRef TOKEN = new TokenRef("polygon-amoy", new WalletAddress("0x" + "12".repeat(20)), "7");
	private static final UUID ADC = UUID.randomUUID();

	@Test
	void noProviderTypeIsReachableFromTheBlockchainPort() {
		assertThat(PortLeakDetector.leaks(BlockchainPort.class, OWN)).isEmpty();
	}

	@Test
	void everyChangingCallEndsInTheIdempotencyKeyAndTheSurfaceIsTheKnownOne() {
		for (String name : List.of("submitMint", "submitMintBatch", "submitTransfer",
				"submitBurn")) {
			Method method = method(name);
			assertThat(method.getParameterTypes()[method.getParameterCount() - 1]).as(name).isEqualTo(String.class);
		}
		assertThat(method("submitMint").getParameterTypes()).containsExactly(UUID.class, WalletAddress.class,
				ProofHash.class, ProofHash.class, String.class);
		assertThat(Arrays.stream(BlockchainPort.class.getDeclaredMethods()).map(Method::getName))
				.containsExactlyInAnyOrder("submitMint", "submitMintBatch", "findMint", "findMintBatch",
						"observedEvents", "fenceMintKey", "isMintKeyFenced", "submitTransfer", "findTransfer",
						"submitBurn", "findBurn");
	}

	private static Method method(String name) {
		return Arrays.stream(BlockchainPort.class.getDeclaredMethods()).filter(m -> m.getName().equals(name))
				.findFirst().orElseThrow();
	}

	@Test
	void addressesHashesAndTokensAreValidatedPublicValues() {
		assertThat(new WalletAddress(ADDRESS.toUpperCase().replace("0X", "0x")).value()).isEqualTo(ADDRESS);
		assertThat(new ProofHash(HASH.toUpperCase()).hex()).isEqualTo(HASH);
		for (String bad : List.of("", "0x12", ADDRESS + "0", "ab".repeat(20), "0x" + "zz".repeat(20),
				"0x" + "0".repeat(40))) {
			assertThatThrownBy(() -> new WalletAddress(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
		}
		for (String bad : List.of("", "cd", HASH + "0", "0x" + HASH)) {
			assertThatThrownBy(() -> new ProofHash(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
		}
		assertThatThrownBy(() -> new TransactionHash("0x12")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new WalletAddress(null)).isInstanceOf(NullPointerException.class);
		WalletAddress contract = new WalletAddress(ADDRESS);
		for (String bad : List.of("", "01", "-1", "1.5", "x")) {
			assertThatThrownBy(() -> new TokenRef("polygon-amoy", contract, bad)).as(bad)
					.isInstanceOf(IllegalArgumentException.class);
		}
		assertThatThrownBy(() -> new TokenRef("Polygon Amoy", contract, "1"))
				.isInstanceOf(IllegalArgumentException.class);
		assertThat(new TokenRef("polygon-amoy", contract, "0").tokenId()).isEqualTo("0");
	}

	@Test
	void theMintLifecycleFollowsD03() {
		assertThat(MintState.SUBMITTED.allowedNext()).containsExactlyInAnyOrder(MintState.CONFIRMING,
				MintState.CONFIRMED, MintState.FAILED);
		assertThat(MintState.CONFIRMING.allowedNext()).containsExactlyInAnyOrder(MintState.CONFIRMED,
				MintState.REVERTED, MintState.FAILED);
		assertThat(MintState.REVERTED.allowedNext()).containsExactlyInAnyOrder(MintState.SUBMITTED,
				MintState.CONFIRMING, MintState.CONFIRMED, MintState.FAILED);
		assertThat(MintState.CONFIRMED.allowedNext()).isEmpty();
		assertThat(MintState.FAILED.allowedNext()).isEmpty();
		assertThat(EnumSet.allOf(MintState.class)).filteredOn(MintState::isFinal)
				.containsExactlyInAnyOrder(MintState.CONFIRMED, MintState.FAILED);
		for (MintState state : MintState.values()) {
			assertThat(state.canMoveTo(state)).as(state + " to itself").isFalse();
		}
	}

	private static MintView view(MintState state, int confirmations, MintFailure failure) {
		boolean seen = state == MintState.CONFIRMING || state == MintState.CONFIRMED;
		return new MintView(ADC, state, seen ? TX : null, seen ? TOKEN : null, seen ? 10L : null, seen ? 0 : null,
				confirmations, 3, failure);
	}

	@Test
	void aMintViewEnforcesWhatEachStateMeans() {
		assertThat(view(MintState.SUBMITTED, 0, null).state()).isEqualTo(MintState.SUBMITTED);
		assertThat(view(MintState.REVERTED, 0, null).state()).isEqualTo(MintState.REVERTED);
		assertThat(view(MintState.CONFIRMING, 2, null).confirmations()).isEqualTo(2);
		assertThat(view(MintState.CONFIRMED, 3, null).requiredConfirmations()).isEqualTo(3);
		assertThat(view(MintState.FAILED, 0, MintFailure.REJECTED).failure()).isEqualTo(MintFailure.REJECTED);
		assertThatThrownBy(() -> view(MintState.FAILED, 0, null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> view(MintState.SUBMITTED, 0, MintFailure.REJECTED))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> view(MintState.CONFIRMED, 2, null)).as("fewer than N").isInstanceOf(
				IllegalArgumentException.class);
		assertThatThrownBy(() -> view(MintState.CONFIRMING, 3, null)).as("N reached is confirmed")
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> view(MintState.CONFIRMING, 0, null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> view(MintState.SUBMITTED, 1, null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new MintView(ADC, MintState.CONFIRMED, TX, null, null, null, 3, 3, null))
				.as("a seen mint needs its token and position").isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new MintView(ADC, MintState.SUBMITTED, null, null, 1L, 0, 0, 3, null))
				.as("position without a transaction").isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new MintView(ADC, MintState.SUBMITTED, null, null, null, null, 0, 0, null))
				.as("N is at least 1").isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void aBatchViewIsSettledOnlyWhenEveryItemIsFinalAndConfirmedOnlyWhenAllAre() {
		MintView done = view(MintState.CONFIRMED, 3, null);
		MintView failed = new MintView(UUID.randomUUID(), MintState.FAILED, null, null, null, null, 0, 3,
				MintFailure.EXPIRED);
		MintView pending = new MintView(UUID.randomUUID(), MintState.SUBMITTED, null, null, null, null, 0, 3, null);
		assertThat(new MintBatchView("k", List.of(done, done)).allConfirmed()).isTrue();
		MintBatchView mixed = new MintBatchView("k", List.of(done, failed));
		assertThat(mixed.settled()).isTrue();
		assertThat(mixed.allConfirmed()).isFalse();
		MintBatchView open = new MintBatchView("k", List.of(failed, pending));
		assertThat(open.settled()).as("a token may still appear").isFalse();
		assertThatThrownBy(() -> new MintBatchView("k", List.of())).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void aBatchIsNonEmptyBoundedHasDistinctAdcsAndCannotBeChangedAfterwards() {
		MintItem one = item(UUID.randomUUID());
		assertThatThrownBy(() -> new MintBatch(List.of())).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new MintBatch(List.of(one, one))).isInstanceOf(IllegalArgumentException.class);
		List<MintItem> many = new ArrayList<>();
		for (int i = 0; i < 501; i++) {
			many.add(item(UUID.randomUUID()));
		}
		assertThatThrownBy(() -> new MintBatch(many)).isInstanceOf(IllegalArgumentException.class);
		assertThat(new MintBatch(many.subList(0, 500)).items()).hasSize(500);
		ArrayList<MintItem> source = new ArrayList<>(List.of(one));
		MintBatch batch = new MintBatch(source);
		source.add(item(UUID.randomUUID()));
		assertThat(batch.items()).containsExactly(one);
		assertThatThrownBy(() -> batch.items().add(one)).isInstanceOf(UnsupportedOperationException.class);
	}

	private static MintItem item(UUID adc) {
		return new MintItem(adc, new WalletAddress(ADDRESS), new ProofHash(HASH), new ProofHash(HASH));
	}

	private static ObservedChainEvent event(ChainEventType type, WalletAddress from, WalletAddress to,
			ChainEventState state) {
		return new ObservedChainEvent(type, TX, 10, 0, TOKEN, from, to, 1, state);
	}

	@Test
	void anObservedEventHasTheAddressesItsTypeImplies() {
		WalletAddress wallet = new WalletAddress(ADDRESS);
		assertThat(event(ChainEventType.MINT, null, wallet, ChainEventState.CONFIRMED).type())
				.isEqualTo(ChainEventType.MINT);
		assertThat(event(ChainEventType.BURN, wallet, null, ChainEventState.REVERTED).state())
				.isEqualTo(ChainEventState.REVERTED);
		assertThat(event(ChainEventType.TRANSFER, wallet, wallet, ChainEventState.CONFIRMING).from())
				.isEqualTo(wallet);
		assertThat(new ObservedChainEvent(ChainEventType.OTHER, TX, 1, 0, null, null, null, 0,
				ChainEventState.CONFIRMING).token()).isNull();
		assertThatThrownBy(() -> event(ChainEventType.TRANSFER, null, wallet, ChainEventState.CONFIRMED))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> event(ChainEventType.MINT, null, null, ChainEventState.CONFIRMED))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> event(ChainEventType.MINT, wallet, wallet, ChainEventState.CONFIRMED))
				.as("a mint has no sender").isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> event(ChainEventType.BURN, wallet, wallet, ChainEventState.CONFIRMED))
				.as("a burn has no recipient").isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new ObservedChainEvent(ChainEventType.MINT, TX, -1, 0, TOKEN, null, wallet, 0,
				ChainEventState.CONFIRMED)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new ObservedChainEvent(ChainEventType.MINT, TX, 1, 0, null, null, wallet, 0,
				ChainEventState.CONFIRMED)).isInstanceOf(NullPointerException.class);
		assertThat(new ChainEventPage(List.of(), "").events()).isEmpty();
		assertThatThrownBy(() -> new ChainEventPage(List.of(), "x".repeat(201)))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void unavailableAndConflictAreKindsOfBlockchainException() {
		assertThat(new BlockchainUnavailableException("later")).isInstanceOf(BlockchainException.class);
		assertThat(new IdempotencyConflictException("other content")).isInstanceOf(BlockchainException.class)
				.isNotInstanceOf(BlockchainUnavailableException.class);
	}
}
