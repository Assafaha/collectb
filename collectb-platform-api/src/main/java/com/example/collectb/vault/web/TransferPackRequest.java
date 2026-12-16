package com.example.collectb.vault.web;

import java.util.UUID;

/** Who receives the pack: the recipient's collector id, which their profile returns. */
public record TransferPackRequest(UUID recipientCollectorId) {
}
