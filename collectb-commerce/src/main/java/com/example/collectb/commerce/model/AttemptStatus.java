package com.example.collectb.commerce.model;

/** Where the money stands at the provider. Keep in sync with the CHECK constraint in 011-commerce.xml. */
public enum AttemptStatus {
	CREATED, AUTHORIZED, CAPTURED, VOIDED, FAILED, REFUNDED
}
