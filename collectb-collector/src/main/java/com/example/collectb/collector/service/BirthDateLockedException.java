package com.example.collectb.collector.service;

/** The birth date was confirmed once and cannot be changed by the collector. */
public class BirthDateLockedException extends RuntimeException {

	public BirthDateLockedException() {
		super("The birth date is already confirmed and cannot be changed");
	}
}
