package com.example.collectb.commerce.service;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.commerce.model.AttemptStatus;
import com.example.collectb.commerce.model.OrderStatus;
import com.example.collectb.commerce.repository.PaymentAttemptRepository;
import com.example.collectb.commerce.repository.PurchaseOrderRepository;

/** The sale a pack came from. Internal, with no authorization of its own. */
@Service
public class SoldPackQueryService {

	public record Sale(UUID orderId, UUID buyerCollectorId) {
	}

	private final PurchaseOrderRepository orders;
	private final PaymentAttemptRepository attempts;

	public SoldPackQueryService(PurchaseOrderRepository orders, PaymentAttemptRepository attempts) {
		this.orders = orders;
		this.attempts = attempts;
	}

	/** Those of the given packs that pass {@link #fulfilledSale}, for lists: read without locks. */
	@Transactional(readOnly = true)
	public Set<UUID> paidAmong(Collection<UUID> packIds) {
		return packIds.isEmpty() ? Set.of() : orders.findPaidPackIds(packIds);
	}

	/**
	 * Empty unless the order was filled and its money is still with us: a refund the provider reports leaves the order
	 * filled. Locks the order in the caller's transaction, so a report that arrives meanwhile waits. Lock it before the
	 * pack.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<Sale> fulfilledSale(UUID packId) {
		return orders.findIdByPackId(packId)
				.flatMap(orders::lockById)
				.filter(order -> order.getStatus() == OrderStatus.FULFILLED)
				.filter(order -> attempts.findByTransactionId(order.getTransactionId())
						.map(attempt -> attempt.getStatus() != AttemptStatus.REFUNDED).orElse(false))
				.map(order -> new Sale(order.getOrderId(), order.getBuyerCollectorId()));
	}
}
