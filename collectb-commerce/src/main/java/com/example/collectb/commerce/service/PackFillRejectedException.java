package com.example.collectb.commerce.service;

/** A paid pack cannot be filled as it is. The reason is a code, never contents. */
public class PackFillRejectedException extends RuntimeException {

	private final String reason;
	private final boolean permanent;

	public PackFillRejectedException(String reason, boolean permanent, Throwable cause) {
		super(reason, cause);
		this.reason = reason;
		this.permanent = permanent;
	}

	public String reason() {
		return reason;
	}

	/** Retrying cannot help. */
	public boolean permanent() {
		return permanent;
	}
}
