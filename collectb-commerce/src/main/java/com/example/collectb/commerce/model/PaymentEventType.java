package com.example.collectb.commerce.model;

/** What a provider reports. Keep in sync with the CHECK constraint in 011-commerce.xml. */
public enum PaymentEventType {
	AUTHORIZED, CAPTURED, FAILED, VOIDED, REFUNDED
}
