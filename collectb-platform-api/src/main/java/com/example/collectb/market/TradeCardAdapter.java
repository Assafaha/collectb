package com.example.collectb.market;

import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.adc.service.CardTransfer;
import com.example.collectb.adc.service.CardNotFoundException;
import com.example.collectb.adc.service.CardNotMovableException;
import com.example.collectb.adc.service.CardReservationService;
import com.example.collectb.adc.service.CardReservationService.Purpose;
import com.example.collectb.adc.service.CardTransferService;
import com.example.collectb.cardtransfer.CardTransferred;
import com.example.collectb.commerce.model.TradeOrder;
import com.example.collectb.commerce.service.BuyerNotEligibleException;
import com.example.collectb.commerce.service.CheckoutBuyerPolicy;
import com.example.collectb.commerce.service.SoldPackQueryService;
import com.example.collectb.commerce.service.TradeCardPort;
import com.example.collectb.commerce.service.TradeNotAllowedException;
import com.example.collectb.market.service.BidService;
import com.example.collectb.outbox.service.OutboxWriter;

/** What a sale between collectors does to the card and the bid (TR-10). Locks the bid before the card. */
@Component
class TradeCardAdapter implements TradeCardPort {

	private final CheckoutBuyerPolicy traders;
	private final CardReservationService reservations;
	private final CardTransferService transfers;
	private final BidService bids;
	private final OutboxWriter outbox;
	private final SoldPackQueryService sales;

	TradeCardAdapter(CheckoutBuyerPolicy traders, CardReservationService reservations, CardTransferService transfers,
			BidService bids, OutboxWriter outbox, SoldPackQueryService sales) {
		this.traders = traders;
		this.reservations = reservations;
		this.transfers = transfers;
		this.bids = bids;
		this.outbox = outbox;
		this.sales = sales;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public void requireStillSellable(TradeOrder trade) {
		requireTrader(trade.buyerCollectorId(), "BUYER_NOT_ALLOWED");
		requireTrader(trade.sellerCollectorId(), "SELLER_NOT_ALLOWED");
		try {
			requirePackPaid(trade);
			reservations.requireMovable(Purpose.SALE, trade.tradeId());
		}
		catch (CardNotFoundException | CardNotMovableException e) {
			throw new TradeNotAllowedException("CARD_NOT_MOVABLE");
		}
	}

	/** A card whose pack was refunded stays where it is. Locks the pack's sale, so it comes before the card. */
	private void requirePackPaid(TradeOrder trade) {
		reservations.requireHeld(trade.adcId(), trade.sellerCollectorId()).ifPresent(pack -> {
			if (sales.fulfilledSale(pack).isEmpty()) {
				throw CardNotMovableException.held();
			}
		});
	}

	private void requireTrader(UUID collectorId, String reason) {
		try {
			traders.requireEligible(collectorId);
		}
		catch (BuyerNotEligibleException e) {
			throw new TradeNotAllowedException(reason);
		}
	}

	/** The collectors are not checked again: once the money is taken the sale is finished. */
	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public void deliver(TradeOrder trade) {
		bids.complete(trade.tradeId());
		CardTransfer transfer;
		try {
			requirePackPaid(trade);
			transfer = transfers.transfer(Purpose.SALE, trade.tradeId(), trade.buyerCollectorId());
		}
		catch (CardNotFoundException | CardNotMovableException e) {
			throw new TradeNotAllowedException("CARD_NOT_MOVABLE");
		}
		outbox.append(CardTransferred.TYPE, trade.adcId(), new CardTransferred(trade.adcId(), transfer.transferId()));
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public void release(TradeOrder trade) {
		bids.reopen(trade.tradeId());
		reservations.release(Purpose.SALE, trade.tradeId());
	}
}
