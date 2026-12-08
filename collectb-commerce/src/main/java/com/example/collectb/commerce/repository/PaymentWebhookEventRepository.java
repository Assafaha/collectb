package com.example.collectb.commerce.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.collectb.commerce.entity.PaymentWebhookEvent;

public interface PaymentWebhookEventRepository extends JpaRepository<PaymentWebhookEvent, UUID> {

	/** Returns 0 when this provider event was already recorded. */
	@Modifying
	@Query(value = """
			insert into payment_webhook_event
					(event_id, provider, provider_event_id, attempt_id, event_type, outcome, provider_ref, amount_minor,
					 currency, payload_sha256, received_at)
			values (:eventId, :provider, :providerEventId, :attemptId, :eventType, :outcome, :providerRef, :amountMinor,
					:currency, :payloadSha256, now())
			on conflict (provider, provider_event_id) do nothing
			""", nativeQuery = true)
	int insertIfNew(@Param("eventId") UUID eventId, @Param("provider") String provider,
			@Param("providerEventId") String providerEventId, @Param("attemptId") UUID attemptId,
			@Param("eventType") String eventType, @Param("outcome") String outcome,
			@Param("providerRef") String providerRef, @Param("amountMinor") long amountMinor,
			@Param("currency") String currency,
			@Param("payloadSha256") String payloadSha256);
}
