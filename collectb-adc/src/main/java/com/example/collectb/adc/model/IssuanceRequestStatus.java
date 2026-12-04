package com.example.collectb.adc.model;

/** How an issuance request was handled. Issuance progress itself lives on the ADC. Keep in sync with {@code ck_issuance_request_status}. */
public enum IssuanceRequestStatus {
	RECEIVED, ACCEPTED, REJECTED
}
