package com.example.collectb.commerce.service;

/** There is no active block rule with that id. */
public class PurchaseBlockRuleNotFoundException extends RuntimeException {

	public PurchaseBlockRuleNotFoundException() {
		super("No such rule");
	}
}
