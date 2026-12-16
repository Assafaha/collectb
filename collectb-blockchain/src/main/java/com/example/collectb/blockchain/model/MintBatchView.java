package com.example.collectb.blockchain.model;

import java.util.List;
import java.util.Objects;

/**
 * The views of one batch, in the order of the submitted {@link MintBatch}, under the batch's idempotency key. A batch
 * is one logical unit that is submitted and retried as a whole, but an adapter may use several transactions, so items
 * can end differently. A caller may treat the pack as failed only when the batch is {@link #settled()} and not
 * {@link #allConfirmed()}: until then a token may still appear.
 */
public record MintBatchView(String idempotencyKey, List<MintView> items) {

	public MintBatchView {
		Objects.requireNonNull(idempotencyKey, "idempotencyKey");
		items = List.copyOf(Objects.requireNonNull(items, "items"));
		if (items.isEmpty()) {
			throw new IllegalArgumentException("a batch has at least one item");
		}
	}

	public boolean allConfirmed() {
		return items.stream().allMatch(item -> item.state() == MintState.CONFIRMED);
	}

	/** Whether every item reached a final state. */
	public boolean settled() {
		return items.stream().allMatch(item -> item.state().isFinal());
	}
}
