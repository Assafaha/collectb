package com.example.collectb.vault.web;

import java.time.Instant;
import java.util.UUID;

import com.example.collectb.adc.service.PackTransfer;

/** A transfer the ledger has made. It holds nothing about the pack's contents. */
public record PackTransferResponse(UUID transferId, UUID packId, UUID recipientCollectorId, Instant transferredAt) {

	static PackTransferResponse from(PackTransfer transfer) {
		return new PackTransferResponse(transfer.transferId(), transfer.packId(), transfer.toCollectorId(),
				transfer.at());
	}
}
