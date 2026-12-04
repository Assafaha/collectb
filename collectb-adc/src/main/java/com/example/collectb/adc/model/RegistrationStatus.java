package com.example.collectb.adc.model;

/** State of a registry entry. Keep in sync with {@code ck_registry_entry_status}. */
public enum RegistrationStatus {
	REGISTERED, DISPUTED, REVOKED, SUPERSEDED
}
