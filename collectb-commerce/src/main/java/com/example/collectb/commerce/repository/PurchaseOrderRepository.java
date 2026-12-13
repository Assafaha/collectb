package com.example.collectb.commerce.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.collectb.commerce.entity.PurchaseOrder;
import com.example.collectb.commerce.model.OrderStatus;

public interface PurchaseOrderRepository extends JpaRepository<PurchaseOrder, UUID> {

	Optional<PurchaseOrder> findByBuyerCollectorIdAndIdempotencyKey(UUID buyerCollectorId, String idempotencyKey);

	long countByBuyerCollectorIdAndStatusIn(UUID buyerCollectorId, Collection<OrderStatus> statuses);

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
			order by o.expiresAt
			""")
	List<UUID> findExpiredIds(@Param("now") Instant now, Limit limit);
}
