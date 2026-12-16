package com.example.collectb.adc.service;

/** The pack has no such mint attempt. */
public class PackMintNotFoundException extends RuntimeException {

	private static final long serialVersionUID = 1L;

	public PackMintNotFoundException() {
		super("This pack has no such mint attempt");
	}
}
