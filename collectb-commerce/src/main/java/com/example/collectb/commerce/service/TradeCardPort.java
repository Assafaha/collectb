package com.example.collectb.commerce.service;

import com.example.collectb.commerce.model.TradeOrder;

/**
 * The card, the agreement and the two people behind a trade order. Implemented in the Platform API over the ADC, Market
 * and Collector contexts. Every method runs in the caller's transaction, which has the trade order locked.
 */
public interface TradeCardPort {

	/** @throws TradeNotAllowedException one of the two collectors, or the card, may not trade now */
	void requireStillSellable(TradeOrder trade);

	/** Gives the buyer the card and closes the bid. @throws TradeNotAllowedException the card can no longer move */
	void deliver(TradeOrder trade);

	/** There is no sale: frees the card and opens the bid again. */
	void release(TradeOrder trade);
}
