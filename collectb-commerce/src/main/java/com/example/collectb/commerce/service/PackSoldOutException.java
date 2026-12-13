package com.example.collectb.commerce.service;

/** Every copy of something the pack needs is sold or held. */
public class PackSoldOutException extends RuntimeException {

	public PackSoldOutException() {
		super("The pack is sold out");
	}
}
