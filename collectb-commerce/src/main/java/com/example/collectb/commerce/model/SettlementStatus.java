package com.example.collectb.commerce.model;

/** The state of a settlement. Keep in sync with the CHECK constraint in 011-commerce.xml. */
public enum SettlementStatus {
	PENDING, SETTLED, FAILED, REFUNDED
}
