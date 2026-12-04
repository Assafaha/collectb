package com.example.collectb.adc.model;

/** State of one ownership interval. Open intervals are ACTIVE or TRANSFER_PENDING; keep in sync with {@code ck_ownership_record_status}. */
public enum OwnershipStatus {
	ACTIVE, TRANSFER_PENDING, TRANSFERRED, REVOKED, RECOVERED;

	public boolean isOpen() {
		return this == ACTIVE || this == TRANSFER_PENDING;
	}
}
