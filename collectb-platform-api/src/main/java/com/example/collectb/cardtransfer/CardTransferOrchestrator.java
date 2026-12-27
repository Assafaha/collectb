package com.example.collectb.cardtransfer;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.example.collectb.adc.service.CardTransferChainService;
import com.example.collectb.adc.service.CardTransferChainService.Head;
import com.example.collectb.adc.service.CardTransferChainService.Work;
import com.example.collectb.blockchain.model.MintState;
import com.example.collectb.blockchain.model.TransferView;
import com.example.collectb.blockchain.model.WalletAddress;
import com.example.collectb.blockchain.service.BlockchainPort;
import com.example.collectb.blockchain.service.BlockchainUnavailableException;
import com.example.collectb.blockchain.service.TransferNotReadyException;
import com.example.collectb.collector.service.CollectorEligibilityPolicy;
import com.example.collectb.collector.service.CollectorEligibilityResult;
import com.example.collectb.custody.model.CustodyWallet;
import com.example.collectb.custody.model.WalletStatus;
import com.example.collectb.custody.service.CustodyException;
import com.example.collectb.custody.service.CustodyPort;

/**
 * Makes the chain follow the ledger for single-card transfers (TR-04), as the pack transfer orchestrator does for
 * sealed packs: one step per run and transfer, with no transaction open, and always the same key until that attempt is
 * recorded FAILED. The only sender of these transfers, so a suspended, closed or ineligible recipient is checked in one
 * place. A card moves again only once this is confirmed, so there is never an order to keep.
 */
@Component
@ConditionalOnProperty(name = "collectb.card-transfer.enabled", havingValue = "true")
public class CardTransferOrchestrator {

	private static final Logger log = LoggerFactory.getLogger(CardTransferOrchestrator.class);

	private final CardTransferChainService transfers;
	private final CustodyPort custody;
	private final BlockchainPort blockchain;
	private final CollectorEligibilityPolicy eligibility;
	private final Duration resubmitAfter;
	private final Duration stuckAfter;

	public CardTransferOrchestrator(CardTransferChainService transfers, CustodyPort custody, BlockchainPort blockchain,
			CollectorEligibilityPolicy eligibility,
			@Value("${collectb.card-transfer.resubmit-after:PT2M}") Duration resubmitAfter,
			@Value("${collectb.card-transfer.stuck-after:PT1H}") Duration stuckAfter) {
		this.transfers = transfers;
		this.custody = custody;
		this.blockchain = blockchain;
		this.eligibility = eligibility;
		this.resubmitAfter = resubmitAfter;
		this.stuckAfter = stuckAfter;
	}

	/** One pass over the transfers that are not confirmed; returns how many were looked at. */
	public int runOnce() {
		if (TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("Do not run the card transfers inside a transaction");
		}
		// after the commit of the flag, so an alert is raised once. The alert is this line: match on card_transfer_stuck
		transfers.markStuck(stuckAfter).forEach(stuck -> log.error("card_transfer_stuck transfer_id={} adc_id={} status={}",
				stuck.transferId(), stuck.adcId(), stuck.status()));
		List<Head> heads = transfers.openHeads(50, resubmitAfter);
		for (Head head : heads) {
			try {
				step(head);
			}
			catch (BlockchainUnavailableException | TransferNotReadyException | CustodyException e) {
				log.info("Card transfer waits, will retry: transfer={} {}", head.transferId(),
						e.getClass().getSimpleName());
			}
			catch (RuntimeException e) {
				log.warn("Card transfer step failed: transfer={} {}", head.transferId(), e.getClass().getSimpleName());
			}
			finally {
				transfers.touch(head.transferId());
			}
		}
		return heads.size();
	}

	private void step(Head head) {
		Optional<TransferView> known = blockchain.findTransfer(head.key());
		if (known.isEmpty()) {
			send(head, null);
			return;
		}
		TransferView view = known.get();
		if (view.state() == MintState.FAILED && head.status().equals("FAILED")) {
			send(head, null);
		}
		else if (view.state() == MintState.SUBMITTED
				&& (head.status().equals("PENDING") || view.transactionHash() == null && head.resendDue())) {
			send(head, view);
		}
		else {
			record(head.transferId(), head.attempt(), view, false);
		}
	}

	/** @param sent what the chain module already has under the head's key, when this is a repeat */
	private void send(Head head, TransferView sent) {
		Optional<Work> work = transfers.prepare(head.transferId(), head.attempt());
		if (work.isEmpty()) {
			return;
		}
		Optional<WalletAddress> wallet = wallet(head);
		if (wallet.isEmpty()) {
			return;
		}
		if (sent != null && !sent.to().equals(wallet.get())) {
			log.error("card_transfer_wallet_changed transfer_id={}: the recipient's wallet is not the one the stored "
					+ "request names", head.transferId());
			return;
		}
		record(head.transferId(), work.get().attempt(),
				blockchain.submitTransfer(List.of(head.adcId()), wallet.get(), work.get().key()), true);
	}

	private Optional<WalletAddress> wallet(Head head) {
		// before custody is asked, so that no wallet is created for a collector who may not receive one
		if (!(eligibility.evaluate(head.toCollectorId()) instanceof CollectorEligibilityResult.Eligible)) {
			return Optional.empty();
		}
		CustodyWallet wallet = custody.resolveOrCreateWallet(head.toCollectorId(), "card-transfer:" + head.transferId());
		if (wallet.status() != WalletStatus.ACTIVE) {
			return Optional.empty();
		}
		return custody.findActiveWalletAddress(wallet.walletId()).map(WalletAddress::new);
	}

	private void record(java.util.UUID transferId, int attempt, TransferView view, boolean sent) {
		switch (view.state()) {
			case CONFIRMED -> transfers.confirmed(transferId, attempt);
			case FAILED -> transfers.failed(transferId, attempt);
			default -> transfers.submitted(transferId, attempt, sent);
		}
	}
}
