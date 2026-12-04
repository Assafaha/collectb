package com.example.collectb.collector.service;

/** The requested collector status change is not allowed from the collector's current state (HTTP 409). */
public class CollectorStatusTransitionException extends RuntimeException {

	public CollectorStatusTransitionException(String message) {
		super(message);
	}
}
