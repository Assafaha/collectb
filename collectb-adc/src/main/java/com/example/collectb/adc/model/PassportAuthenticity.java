package com.example.collectb.adc.model;

/** What a digital passport says of its card. Keep in sync with {@code ck_digital_passport_authenticity}. */
public enum PassportAuthenticity {
	VERIFIED, SUSPICIOUS, DISPUTED, REVOKED, RECOVERED
}
