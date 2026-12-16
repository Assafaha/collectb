package com.example.collectb.vault;

/** The recipient does not exist or may not receive. One message for both, so it does not say which. */
public class PackRecipientNotEligibleException extends RuntimeException {

	public PackRecipientNotEligibleException() {
		super("This recipient cannot receive the pack");
	}
}
