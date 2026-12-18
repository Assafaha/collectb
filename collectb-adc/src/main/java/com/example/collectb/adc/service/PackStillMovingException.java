package com.example.collectb.adc.service;

/** The pack's last transfer has not reached the chain yet: it is passed on only once that is confirmed (PK-34g). */
public class PackStillMovingException extends PackNotTransferableException {

	public PackStillMovingException() {
		super("This pack is still moving to you. You can pass it on once that is done.");
	}
}
