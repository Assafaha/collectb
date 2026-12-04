package com.example.collectb.adc.model;

/**
 * State of one serial in the limited-edition pool (decision D-01). Keep in sync with
 * {@code ck_edition_serial_status} in 008-adc.xml. The allocation rules arrive with A-04.
 */
public enum EditionSerialStatus {
	FREE, RESERVED, CONFIRMED
}
