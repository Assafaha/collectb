package com.example.collectb.adc.service;

/** A card in the pack is not issued yet: a pack stays with its buyer until its mint is confirmed (PK-34f). */
public class PackNotMintedYetException extends PackNotTransferableException {

	public PackNotMintedYetException() {
		super("This pack is still being confirmed. You can transfer it once that is done.");
	}
}
