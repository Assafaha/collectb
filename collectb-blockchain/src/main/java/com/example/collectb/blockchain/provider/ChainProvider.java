package com.example.collectb.blockchain.provider;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.collectb.blockchain.model.BurnItem;
import com.example.collectb.blockchain.model.BurnView;
import com.example.collectb.blockchain.model.ChainEventPage;
import com.example.collectb.blockchain.model.MintItem;
import com.example.collectb.blockchain.model.MintView;
import com.example.collectb.blockchain.model.TokenRef;
import com.example.collectb.blockchain.model.TransferView;
import com.example.collectb.blockchain.model.WalletAddress;

/**
 * The blockchain context's side of a chain provider (D-03: sandbox first, Polygon Amoy before a public launch). The
 * service behind {@code BlockchainPort} (B-04) persists its intent, calls this, and records the answer; nothing outside
 * the blockchain context uses it. Only platform types appear: no chain library, key or provider class.
 *
 * <p>Every changing call carries a request key, stable per intent: repeating it with the same content returns the
 * current view of the first submission and submits nothing more; other content under the key is an
 * {@code IdempotencyConflictException}. A call that cannot be completed throws {@code BlockchainUnavailableException}
 * (retry with the same key). A request the chain then fails shows up as a FAILED view. Messages never carry provider
 * responses.
 */
public interface ChainProvider {

	/**
	 * Submits the items as one transaction (a single mint is a batch of one; the log index is the position). The
	 * views are in the order of the items and start SUBMITTED unless the chain refused them.
	 */
	List<MintView> submitMints(List<MintItem> items, String requestKey);

	/** The current view of one item of an earlier submission, which is how a pending mint is found to be confirmed. */
	Optional<MintView> findMint(String requestKey, UUID adcId);

	/**
	 * Submits the move of all {@code tokens} from one wallet to another as one transaction, signed by the platform's
	 * operator account: all of them move or none does. The events are TRANSFER events, the log index is the position.
	 */
	default TransferView submitTransfer(List<TokenRef> tokens, WalletAddress from, WalletAddress to,
			String requestKey) {
		throw new UnsupportedOperationException("this provider does not transfer tokens");
	}

	/** The current view of an earlier transfer submission. */
	default Optional<TransferView> findTransfer(String requestKey) {
		throw new UnsupportedOperationException("this provider does not transfer tokens");
	}

	/**
	 * Submits the destruction of all the tokens as one transaction, signed by the platform's operator account: all are
	 * burned or none is, and FAILED means none was. The events are BURN events, the log index is the position.
	 */
	default BurnView submitBurn(List<BurnItem> items, String requestKey) {
		throw new UnsupportedOperationException("this provider does not burn tokens");
	}

	/** The current view of an earlier burn submission. */
	default Optional<BurnView> findBurn(String requestKey) {
		throw new UnsupportedOperationException("this provider does not burn tokens");
	}

	/** Events in delivery order after {@code cursor}; see {@code BlockchainPort#observedEvents}. */
	ChainEventPage events(String cursor, int limit);
}
