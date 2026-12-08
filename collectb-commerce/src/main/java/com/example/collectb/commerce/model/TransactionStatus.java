package com.example.collectb.commerce.model;

/** Where a sale stands. Keep in sync with the CHECK constraint in 011-commerce.xml. */
public enum TransactionStatus {
	CREATED, RESERVED, PAYMENT_PENDING, SETTLED, FAILED, CANCELLED
}
