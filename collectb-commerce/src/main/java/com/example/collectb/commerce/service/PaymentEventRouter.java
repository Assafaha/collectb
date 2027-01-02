package com.example.collectb.commerce.service;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.example.collectb.commerce.model.EventOutcome;

/** The one entrance for provider reports: hands each to the pack purchase or the sale between collectors it is about. */
@Service
public class PaymentEventRouter {

	private final ObjectProvider<PaymentPort> paymentPort;
	private final PurchaseService purchases;
	private final TradeService trades;

	public PaymentEventRouter(ObjectProvider<PaymentPort> paymentPort, PurchaseService purchases, TradeService trades) {
		this.paymentPort = paymentPort;
		this.purchases = purchases;
		this.trades = trades;
	}

	/** @throws InvalidProviderEventException the signature or the content is not acceptable */
	public EventOutcome onProviderEvent(RawProviderEvent raw) {
		PaymentEvent event = paymentPort.getObject().verifyAndParse(raw);
		return trades.owns(event.merchantReference()) ? trades.onEvent(event)
				: purchases.onProviderEvent(raw).outcome();
	}
}
