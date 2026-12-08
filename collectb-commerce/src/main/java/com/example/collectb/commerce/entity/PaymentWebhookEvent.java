package com.example.collectb.commerce.entity;

import java.util.UUID;

import org.hibernate.annotations.Immutable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A provider event we have processed, kept to recognise a redelivery and to reconcile one that disagrees
 * with our records: what it said about reference, amount and currency, and a hash of the body.
 */
@Entity
@Immutable
@Table(name = "payment_webhook_event")
public class PaymentWebhookEvent {

	@Id
	@Column(name = "event_id")
	private UUID eventId;

	protected PaymentWebhookEvent() {
		// JPA; rows are inserted by the repository's conflict-tolerant statement
	}
}
