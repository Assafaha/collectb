package com.example.collectb.commerce.service;

import java.util.Objects;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.commerce.entity.CommerceTransaction;
import com.example.collectb.commerce.entity.PaymentAttempt;
import com.example.collectb.commerce.model.TransactionStatus;
import com.example.collectb.commerce.repository.CommerceTransactionRepository;
import com.example.collectb.commerce.repository.PaymentAttemptRepository;

/**
 * Records the intent to take a payment, before any provider call, and that the provider accepted it. Internal, with no
 * end-user authorization: the purchase flow (PK-31) authorizes the buyer.
 */
@Service
public class PaymentLedgerService {

	private final CommerceTransactionRepository transactions;
	private final PaymentAttemptRepository attempts;
	private final String sellerOfRecord;

	public PaymentLedgerService(CommerceTransactionRepository transactions, PaymentAttemptRepository attempts,
			@Value("${collectb.commerce.seller-of-record:COLLECTB_PLATFORM}") String sellerOfRecord) {
		this.transactions = transactions;
		this.attempts = attempts;
		this.sellerOfRecord = sellerOfRecord;
	}

	@Transactional
	public OpenedSale open(NewSale sale, String provider) {
		Objects.requireNonNull(sale.brandTermsId(), "brandTermsId");
		if (sale.priceMinor() <= 0) {
			throw new IllegalArgumentException("priceMinor must be positive");
		}
		if (sale.platformFeeBps() < 0 || sale.platformFeeBps() > 10_000) {
			throw new IllegalArgumentException("platformFeeBps must be between 0 and 10000");
		}
		CommerceTransaction transaction = transactions.save(new CommerceTransaction(sale.buyerCollectorId(),
				sale.brandId(), sale.packDefinitionId(), sale.brandTermsId(), sellerOfRecord, sale.priceMinor(),
				sale.currency(), sale.platformFeeBps()));
		PaymentAttempt attempt = attempts.save(new PaymentAttempt(transaction.getTransactionId(), provider,
				sale.priceMinor(), sale.currency()));
		return new OpenedSale(transaction.getTransactionId(), attempt.getAttemptId(), attempt.getAmountMinor(),
				attempt.getCurrency());
	}

	/** Safe to repeat, and safe after events have already moved the sale on. */
	@Transactional
	public void markSubmitted(java.util.UUID attemptId, String providerRef) {
		PaymentAttempt attempt = attempts.lockById(attemptId)
				.orElseThrow(() -> new UnknownPaymentException("No payment attempt " + attemptId));
		attempt.identifiedAs(providerRef);
		CommerceTransaction transaction = transactions.lockById(attempt.getTransactionId()).orElseThrow();
		if (transaction.getStatus() == TransactionStatus.CREATED
				|| transaction.getStatus() == TransactionStatus.RESERVED) {
			transaction.moveTo(TransactionStatus.PAYMENT_PENDING);
		}
	}
}
