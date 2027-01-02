package com.example.collectb.commerce.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.collectb.commerce.entity.PurchaseOrder;
import com.example.collectb.commerce.model.OrderStatus;

public interface PurchaseOrderRepository extends JpaRepository<PurchaseOrder, UUID> {

	Optional<PurchaseOrder> findByBuyerCollectorIdAndIdempotencyKey(UUID buyerCollectorId, String idempotencyKey);

	@Query("select o.orderId from PurchaseOrder o where o.packId = :packId")
	Optional<UUID> findIdByPackId(@Param("packId") UUID packId);

	/** Those of the given packs whose sale was filled and not refunded since. */
	@Query("""
			select o.packId from PurchaseOrder o, PaymentAttempt a
			where a.transactionId = o.transactionId and o.packId in :packIds
			  and o.status = com.example.collectb.commerce.model.OrderStatus.FULFILLED
			  and a.status <> com.example.collectb.commerce.model.AttemptStatus.REFUNDED
			""")
	Set<UUID> findPaidPackIds(@Param("packIds") Collection<UUID> packIds);

	long countByBuyerCollectorIdAndStatusIn(UUID buyerCollectorId, Collection<OrderStatus> statuses);

	long countByBuyerCollectorIdAndPackDefinitionIdAndStatusIn(UUID buyerCollectorId, UUID packDefinitionId,
			Collection<OrderStatus> statuses);

	long countByBuyerCollectorIdAndStatusInAndCreatedAtAfter(UUID buyerCollectorId, Collection<OrderStatus> statuses,
			Instant since);

	@Query(value = "SELECT * FROM purchase_order WHERE order_id = :id FOR UPDATE", nativeQuery = true)
	Optional<PurchaseOrder> lockById(@Param("id") UUID orderId);

	/** Empty also when another worker has the row, so sweepers never wait for each other. */
	@Query(value = "SELECT * FROM purchase_order WHERE order_id = :id FOR UPDATE SKIP LOCKED", nativeQuery = true)
	Optional<PurchaseOrder> lockByIdIfFree(@Param("id") UUID orderId);

	@Query("""
			select o.orderId from PurchaseOrder o
			where o.status in (com.example.collectb.commerce.model.OrderStatus.HELD,
				com.example.collectb.commerce.model.OrderStatus.PAYMENT_PENDING)
			  and o.expiresAt <= :now
			  and o.captureRequestedAt is null
			order by o.expiresAt
			""")
	List<UUID> findExpiredIds(@Param("now") Instant now, Limit limit);

	/** The order a provider's report is about, found by its reference or by our attempt id echoed back. */
	@Query("""
			select o.orderId from PurchaseOrder o, PaymentAttempt a
			where a.transactionId = o.transactionId and a.provider = :provider
			  and (a.providerRef = :providerRef or a.attemptId = :attemptId)
			""")
	Optional<UUID> findIdByPayment(@Param("provider") String provider, @Param("providerRef") String providerRef,
			@Param("attemptId") UUID attemptId);

	/** Paid and still owed their pack. */
	@Query("""
			select o.orderId from PurchaseOrder o
			where o.status = com.example.collectb.commerce.model.OrderStatus.PAID
			  and o.transactionId is not null
			order by o.lastRecoveryAt nulls first, o.updatedAt
			""")
	List<UUID> findUnfilledIds(Limit limit);

	@Query("""
			select o.orderId from PurchaseOrder o
			where o.status = com.example.collectb.commerce.model.OrderStatus.REFUND_PENDING
			order by o.lastRecoveryAt nulls first, o.updatedAt
			""")
	List<UUID> findRefundPendingIds(Limit limit);

	/** Authorized money to capture or void, and captured money of an ended hold to return. */
	@Query("""
			select o.orderId from PurchaseOrder o, PaymentAttempt a
			where a.transactionId = o.transactionId
			  and (a.status = com.example.collectb.commerce.model.AttemptStatus.AUTHORIZED
				and o.status in (com.example.collectb.commerce.model.OrderStatus.PAYMENT_PENDING,
					com.example.collectb.commerce.model.OrderStatus.EXPIRED,
					com.example.collectb.commerce.model.OrderStatus.CANCELLED,
					com.example.collectb.commerce.model.OrderStatus.FAILED)
				or a.status = com.example.collectb.commerce.model.AttemptStatus.CAPTURED
				and o.status in (com.example.collectb.commerce.model.OrderStatus.EXPIRED,
					com.example.collectb.commerce.model.OrderStatus.CANCELLED,
					com.example.collectb.commerce.model.OrderStatus.FAILED))
			order by o.lastRecoveryAt nulls first, o.updatedAt
			""")
	List<UUID> findAuthorizedIds(Limit limit);

	/**
	 * Sales whose money or pack has not reached where it belongs since before then, and every delivered sale the provider
	 * has since refunded: the buyer holds cards nobody paid for until someone acts.
	 */
	@Query("""
			select count(o) from PurchaseOrder o, PaymentAttempt a
			where a.transactionId = o.transactionId
			  and (o.status = com.example.collectb.commerce.model.OrderStatus.PAID and o.paidAt < :before
				or o.status = com.example.collectb.commerce.model.OrderStatus.FULFILLED
					and a.status = com.example.collectb.commerce.model.AttemptStatus.REFUNDED
				or o.updatedAt < :before and a.updatedAt < :before and (o.status = com.example.collectb.commerce.model.OrderStatus.REFUND_PENDING
					or o.status = com.example.collectb.commerce.model.OrderStatus.PAYMENT_PENDING
						and o.captureRequestedAt is not null
					or o.status in (com.example.collectb.commerce.model.OrderStatus.EXPIRED,
							com.example.collectb.commerce.model.OrderStatus.CANCELLED,
							com.example.collectb.commerce.model.OrderStatus.FAILED)
						and a.status in (com.example.collectb.commerce.model.AttemptStatus.AUTHORIZED,
							com.example.collectb.commerce.model.AttemptStatus.CAPTURED)))
			""")
	long countStuck(@Param("before") Instant before);

	/** Puts the order at the back of the recovery queue, whatever comes of this turn. */
	@Modifying
	@Query("update PurchaseOrder o set o.lastRecoveryAt = :now where o.orderId = :id")
	void stampRecovery(@Param("id") UUID orderId, @Param("now") Instant now);
}
