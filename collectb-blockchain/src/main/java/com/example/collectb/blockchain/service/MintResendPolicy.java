package com.example.collectb.blockchain.service;

import java.util.Collection;
import java.util.UUID;

/**
 * Asked by reconciliation before it sends a stored mint request to the chain again on its own. Whether an ADC may
 * still be minted is not this context's knowledge, so the application supplies the answer. A false answer only
 * postpones the re-send: the request stays open and is asked about again on a later run.
 */
@FunctionalInterface
public interface MintResendPolicy {

	boolean mayResend(Collection<UUID> adcIds);
}
