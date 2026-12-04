package com.example.collectb.adc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.example.collectb.adc.entity.Adc;
import com.example.collectb.adc.model.AdcStateField;
import com.example.collectb.adc.model.AdcTransitionException;
import com.example.collectb.adc.model.AssetStatus;
import com.example.collectb.adc.model.IssuanceStatus;
import com.example.collectb.adc.model.MintStatus;

/**
 * A-03: every allowed and forbidden transition of the three ADC state fields (decision D-02, with the D-01 retry
 * and cancel-from-failed edges), plus the cross-field rules. The expected edges are written out here, independently
 * of the production tables, so the test checks them rather than mirroring them.
 */
class AdcTransitionTest {

	private static final Map<IssuanceStatus, Set<IssuanceStatus>> ISSUANCE_EDGES = Map.of(
			IssuanceStatus.PENDING_ISSUANCE, EnumSet.of(IssuanceStatus.ISSUED, IssuanceStatus.ISSUANCE_FAILED, IssuanceStatus.CANCELLED),
			IssuanceStatus.ISSUANCE_FAILED, EnumSet.of(IssuanceStatus.PENDING_ISSUANCE, IssuanceStatus.CANCELLED),
			IssuanceStatus.ISSUED, EnumSet.noneOf(IssuanceStatus.class),
			IssuanceStatus.CANCELLED, EnumSet.noneOf(IssuanceStatus.class));

	private static final Map<MintStatus, Set<MintStatus>> MINT_EDGES = Map.of(
			MintStatus.NOT_SUBMITTED, EnumSet.of(MintStatus.SUBMITTED),
			MintStatus.SUBMITTED, EnumSet.of(MintStatus.CONFIRMED, MintStatus.FAILED),
			MintStatus.FAILED, EnumSet.of(MintStatus.SUBMITTED),
			MintStatus.CONFIRMED, EnumSet.noneOf(MintStatus.class));

	private static final Map<AssetStatus, Set<AssetStatus>> ASSET_EDGES = Map.of(
			AssetStatus.ACTIVE, EnumSet.of(AssetStatus.FROZEN, AssetStatus.REVOKED, AssetStatus.BURNED),
			AssetStatus.FROZEN, EnumSet.of(AssetStatus.ACTIVE, AssetStatus.REVOKED, AssetStatus.BURNED),
			AssetStatus.REVOKED, EnumSet.noneOf(AssetStatus.class),
			AssetStatus.BURNED, EnumSet.noneOf(AssetStatus.class));

	private static Adc newAdc() {
		return Adc.pending(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1L);
	}

	/** Drives a new ADC through legal moves to the requested state triple; fails the test if it is unreachable. */
	private static Adc adc(IssuanceStatus issuance, MintStatus mint, AssetStatus asset) {
		Adc adc = newAdc();
		switch (mint) {
			case NOT_SUBMITTED -> { }
			case SUBMITTED -> adc.transitionMint(MintStatus.SUBMITTED);
			case CONFIRMED -> {
				adc.transitionMint(MintStatus.SUBMITTED);
				adc.transitionMint(MintStatus.CONFIRMED);
			}
			case FAILED -> {
				adc.transitionMint(MintStatus.SUBMITTED);
				adc.transitionMint(MintStatus.FAILED);
			}
		}
		switch (issuance) {
			case PENDING_ISSUANCE -> { }
			case ISSUED -> adc.transitionIssuance(IssuanceStatus.ISSUED, null);
			case ISSUANCE_FAILED -> adc.transitionIssuance(IssuanceStatus.ISSUANCE_FAILED, "provider error");
			case CANCELLED -> adc.transitionIssuance(IssuanceStatus.CANCELLED, null);
		}
		if (asset != AssetStatus.ACTIVE) {
			adc.transitionAsset(asset);
		}
		return adc;
	}

	private static void assertUnchanged(Adc adc, IssuanceStatus issuance, MintStatus mint, AssetStatus asset,
			String failureReason) {
		assertThat(adc.getIssuanceStatus()).isEqualTo(issuance);
		assertThat(adc.getMintStatus()).isEqualTo(mint);
		assertThat(adc.getAssetStatus()).isEqualTo(asset);
		assertThat(adc.getFailureReason()).isEqualTo(failureReason);
	}

	@Test
	void aNewAdcIsPendingNotSubmittedAndActive() {
		Adc adc = newAdc();

		assertUnchanged(adc, IssuanceStatus.PENDING_ISSUANCE, MintStatus.NOT_SUBMITTED, AssetStatus.ACTIVE, null);
		assertThat(adc.getIssuedAt()).isNull();
		assertThatThrownBy(() -> Adc.pending(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 0L))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void everyIssuanceStatusPairIsAllowedOnlyAlongTheDeclaredEdges() {
		for (IssuanceStatus from : IssuanceStatus.values()) {
			assertThat(from.allowedNext()).isEqualTo(ISSUANCE_EDGES.get(from));
			for (IssuanceStatus to : IssuanceStatus.values()) {
				boolean allowed = ISSUANCE_EDGES.get(from).contains(to);
				assertThat(from.canTransitionTo(to)).as(from + " -> " + to).isEqualTo(allowed);
				// pick the mint status that satisfies the cross-field rule for this target, if the source can hold it
				MintStatus mint = to == IssuanceStatus.ISSUED && from == IssuanceStatus.PENDING_ISSUANCE
						? MintStatus.CONFIRMED : MintStatus.NOT_SUBMITTED;
				Adc adc = adc(from, from == IssuanceStatus.ISSUED ? MintStatus.CONFIRMED : mint, AssetStatus.ACTIVE);
				if (allowed) {
					adc.transitionIssuance(to, "reason");
					assertThat(adc.getIssuanceStatus()).as(from + " -> " + to).isEqualTo(to);
				}
				else {
					assertThatThrownBy(() -> adc.transitionIssuance(to, "reason")).as(from + " -> " + to)
							.isInstanceOf(AdcTransitionException.class);
					assertThat(adc.getIssuanceStatus()).isEqualTo(from);
				}
			}
		}
	}

	@Test
	void everyMintStatusPairIsAllowedOnlyAlongTheDeclaredEdges() {
		for (MintStatus from : MintStatus.values()) {
			assertThat(from.allowedNext()).isEqualTo(MINT_EDGES.get(from));
			for (MintStatus to : MintStatus.values()) {
				boolean allowed = MINT_EDGES.get(from).contains(to);
				assertThat(from.canTransitionTo(to)).as(from + " -> " + to).isEqualTo(allowed);
				Adc adc = adc(IssuanceStatus.PENDING_ISSUANCE, from, AssetStatus.ACTIVE);
				if (allowed) {
					adc.transitionMint(to);
					assertThat(adc.getMintStatus()).as(from + " -> " + to).isEqualTo(to);
				}
				else {
					assertThatThrownBy(() -> adc.transitionMint(to)).as(from + " -> " + to)
							.isInstanceOf(AdcTransitionException.class);
					assertThat(adc.getMintStatus()).isEqualTo(from);
				}
			}
		}
	}

	@Test
	void everyAssetStatusPairIsAllowedOnlyAlongTheDeclaredEdges() {
		for (AssetStatus from : AssetStatus.values()) {
			assertThat(from.allowedNext()).isEqualTo(ASSET_EDGES.get(from));
			for (AssetStatus to : AssetStatus.values()) {
				boolean allowed = ASSET_EDGES.get(from).contains(to);
				assertThat(from.canTransitionTo(to)).as(from + " -> " + to).isEqualTo(allowed);
				Adc adc = adc(IssuanceStatus.ISSUED, MintStatus.CONFIRMED, from);
				if (allowed) {
					adc.transitionAsset(to);
					assertThat(adc.getAssetStatus()).as(from + " -> " + to).isEqualTo(to);
				}
				else {
					assertThatThrownBy(() -> adc.transitionAsset(to)).as(from + " -> " + to)
							.isInstanceOf(AdcTransitionException.class);
					assertThat(adc.getAssetStatus()).isEqualTo(from);
				}
			}
		}
	}

	@Test
	void issuedNeedsAConfirmedMintAndStampsIssuedAt() {
		for (MintStatus mint : new MintStatus[] { MintStatus.NOT_SUBMITTED, MintStatus.SUBMITTED, MintStatus.FAILED }) {
			Adc adc = adc(IssuanceStatus.PENDING_ISSUANCE, mint, AssetStatus.ACTIVE);
			assertThatThrownBy(() -> adc.transitionIssuance(IssuanceStatus.ISSUED, null))
					.isInstanceOf(AdcTransitionException.class).hasMessageContaining("CONFIRMED");
			assertUnchanged(adc, IssuanceStatus.PENDING_ISSUANCE, mint, AssetStatus.ACTIVE, null);
			assertThat(adc.getIssuedAt()).isNull();
		}
		Adc confirmed = adc(IssuanceStatus.PENDING_ISSUANCE, MintStatus.CONFIRMED, AssetStatus.ACTIVE);
		confirmed.transitionIssuance(IssuanceStatus.ISSUED, null);
		assertThat(confirmed.getIssuedAt()).isNotNull();
	}

	@Test
	void failedAndCancelledNeedNoTokenInFlightAndFailedNeedsAReason() {
		for (MintStatus mint : new MintStatus[] { MintStatus.SUBMITTED, MintStatus.CONFIRMED }) {
			for (IssuanceStatus to : new IssuanceStatus[] { IssuanceStatus.ISSUANCE_FAILED, IssuanceStatus.CANCELLED }) {
				Adc adc = adc(IssuanceStatus.PENDING_ISSUANCE, mint, AssetStatus.ACTIVE);
				assertThatThrownBy(() -> adc.transitionIssuance(to, "reason")).as(mint + " " + to)
						.isInstanceOf(AdcTransitionException.class);
				assertUnchanged(adc, IssuanceStatus.PENDING_ISSUANCE, mint, AssetStatus.ACTIVE, null);
			}
		}
		for (MintStatus mint : new MintStatus[] { MintStatus.NOT_SUBMITTED, MintStatus.FAILED }) {
			Adc failed = adc(IssuanceStatus.PENDING_ISSUANCE, mint, AssetStatus.ACTIVE);
			failed.transitionIssuance(IssuanceStatus.ISSUANCE_FAILED, "  provider timeout ");
			assertThat(failed.getFailureReason()).isEqualTo("provider timeout");
			Adc cancelled = adc(IssuanceStatus.PENDING_ISSUANCE, mint, AssetStatus.ACTIVE);
			cancelled.transitionIssuance(IssuanceStatus.CANCELLED, null);
			assertThat(cancelled.getIssuanceStatus()).isEqualTo(IssuanceStatus.CANCELLED);
		}
		for (String reason : new String[] { null, "", "   " }) {
			Adc adc = newAdc();
			assertThatThrownBy(() -> adc.transitionIssuance(IssuanceStatus.ISSUANCE_FAILED, reason))
					.isInstanceOf(AdcTransitionException.class).hasMessageContaining("reason");
			assertUnchanged(adc, IssuanceStatus.PENDING_ISSUANCE, MintStatus.NOT_SUBMITTED, AssetStatus.ACTIVE, null);
		}
	}

	@Test
	void anOverLongFailureReasonAndANullTargetAreRejectedWithoutChangingTheAdc() {
		Adc adc = newAdc();

		assertThatThrownBy(() -> adc.transitionIssuance(IssuanceStatus.ISSUANCE_FAILED, "x".repeat(1001)))
				.isInstanceOf(AdcTransitionException.class).hasMessageContaining("1000");
		assertThat(adc.getFailureReason()).isNull();
		assertThat(adc.getIssuanceStatus()).isEqualTo(IssuanceStatus.PENDING_ISSUANCE);
		assertThatThrownBy(() -> adc.transitionIssuance(null, null)).isInstanceOf(NullPointerException.class);
		assertThatThrownBy(() -> adc.transitionMint(null)).isInstanceOf(NullPointerException.class);
		assertThatThrownBy(() -> adc.transitionAsset(null)).isInstanceOf(NullPointerException.class);
		adc.transitionIssuance(IssuanceStatus.ISSUANCE_FAILED, "x".repeat(1000));
		assertThat(adc.getFailureReason()).hasSize(1000);
	}

	@Test
	void aFailedIssuanceCanBeCancelledToReleaseItsSerial() {
		Adc adc = adc(IssuanceStatus.ISSUANCE_FAILED, MintStatus.FAILED, AssetStatus.ACTIVE);

		adc.transitionIssuance(IssuanceStatus.CANCELLED, null);

		assertThat(adc.getIssuanceStatus()).isEqualTo(IssuanceStatus.CANCELLED);
	}

	@Test
	void mintMovesOnlyWhileTheIssuanceIsPending() {
		for (IssuanceStatus issuance : new IssuanceStatus[] { IssuanceStatus.ISSUED, IssuanceStatus.ISSUANCE_FAILED,
				IssuanceStatus.CANCELLED }) {
			MintStatus mint = issuance == IssuanceStatus.ISSUED ? MintStatus.CONFIRMED : MintStatus.NOT_SUBMITTED;
			Adc adc = adc(issuance, mint, AssetStatus.ACTIVE);
			for (MintStatus to : MintStatus.values()) {
				assertThatThrownBy(() -> adc.transitionMint(to)).as(issuance + " " + to)
						.isInstanceOf(AdcTransitionException.class).hasMessageContaining("PENDING_ISSUANCE");
			}
			assertThat(adc.getMintStatus()).isEqualTo(mint);
		}
	}

	@Test
	void assetMovesOnlyOnceIssued() {
		for (IssuanceStatus issuance : new IssuanceStatus[] { IssuanceStatus.PENDING_ISSUANCE,
				IssuanceStatus.ISSUANCE_FAILED, IssuanceStatus.CANCELLED }) {
			Adc adc = adc(issuance, MintStatus.NOT_SUBMITTED, AssetStatus.ACTIVE);
			for (AssetStatus to : AssetStatus.values()) {
				assertThatThrownBy(() -> adc.transitionAsset(to)).as(issuance + " " + to)
						.isInstanceOf(AdcTransitionException.class).hasMessageContaining("ISSUED");
			}
			assertThat(adc.getAssetStatus()).isEqualTo(AssetStatus.ACTIVE);
		}
	}

	@Test
	void aRetryWalkFailsRetriesResubmitsConfirmsAndIssues() {
		Adc adc = newAdc();
		adc.transitionMint(MintStatus.SUBMITTED);
		adc.transitionMint(MintStatus.FAILED);
		adc.transitionIssuance(IssuanceStatus.ISSUANCE_FAILED, "chain rejected the mint");
		assertThat(adc.getFailureReason()).isEqualTo("chain rejected the mint");

		adc.transitionIssuance(IssuanceStatus.PENDING_ISSUANCE, null);
		assertThat(adc.getFailureReason()).isNull();
		adc.transitionMint(MintStatus.SUBMITTED);
		adc.transitionMint(MintStatus.CONFIRMED);
		adc.transitionIssuance(IssuanceStatus.ISSUED, null);
		adc.transitionAsset(AssetStatus.FROZEN);
		adc.transitionAsset(AssetStatus.ACTIVE);

		assertThat(adc.getIssuanceStatus()).isEqualTo(IssuanceStatus.ISSUED);
		assertThat(adc.getMintStatus()).isEqualTo(MintStatus.CONFIRMED);
		assertThat(adc.getAssetStatus()).isEqualTo(AssetStatus.ACTIVE);
		assertThat(adc.getIssuedAt()).isNotNull();
	}

	@Test
	void aRejectedMoveReportsTheFieldAndStatesAndLeavesTheAdcUnchanged() {
		Adc adc = adc(IssuanceStatus.ISSUED, MintStatus.CONFIRMED, AssetStatus.FROZEN);

		assertThatThrownBy(() -> adc.transitionAsset(AssetStatus.FROZEN)).isInstanceOfSatisfying(
				AdcTransitionException.class, e -> {
					assertThat(e.getField()).isEqualTo(AdcStateField.ASSET);
					assertThat(e.getFrom()).isEqualTo("FROZEN");
					assertThat(e.getTo()).isEqualTo("FROZEN");
				});
		assertThatThrownBy(() -> adc.transitionIssuance(IssuanceStatus.PENDING_ISSUANCE, null))
				.isInstanceOf(AdcTransitionException.class);
		assertThatThrownBy(() -> adc.transitionMint(MintStatus.SUBMITTED)).isInstanceOf(AdcTransitionException.class);
		assertUnchanged(adc, IssuanceStatus.ISSUED, MintStatus.CONFIRMED, AssetStatus.FROZEN, null);
	}
}
