package com.example.collectb.adc.service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.adc.entity.OwnershipRecord;
import com.example.collectb.adc.model.AcquisitionType;
import com.example.collectb.adc.model.OwnershipStatus;
import com.example.collectb.adc.repository.OwnershipRecordRepository;

/**
 * The ownership ledger: it only appends intervals and closes the open one, never overwrites. The database allows at most
 * one open interval per ADC, and changes to an ADC's owner lock its open interval so two changes cannot interleave.
 * Authorization and eligibility of the new owner are the caller's job (issuance, transfer).
 */
@Service
public class OwnershipLedgerService {

	private final OwnershipRecordRepository repository;

	public OwnershipLedgerService(OwnershipRecordRepository repository) {
		this.repository = repository;
	}

	/** Records the first owner of a newly issued ADC. */
	@Transactional
	public OwnershipRecord openInitial(UUID adcId, UUID collectorId, UUID walletId, Instant at) {
		return repository.saveAndFlush(OwnershipRecord.open(adcId, collectorId, walletId, AcquisitionType.ISSUANCE, at));
	}

	/**
	 * Closes the current interval as TRANSFERRED and appends the new owner's interval, atomically.
	 *
	 * @throws SealedPackAdcTransferException the ADC is in a sealed pack, which only moves as a whole
	 * @throws CardNotMovableException        the ADC is reserved; only what reserved it may move it
	 */
	@Transactional
	public OwnershipRecord transfer(UUID adcId, UUID toCollectorId, UUID toWalletId, AcquisitionType acquisition,
			Instant at) {
		if (repository.isInSealedPack(adcId)) {
			throw new SealedPackAdcTransferException(adcId);
		}
		requireNotReserved(adcId);
		return move(adcId, toCollectorId, toWalletId, acquisition, at);
	}

	/** Under the lock on the open interval, which reserving takes too, so no reservation can slip in between. */
	private void requireNotReserved(UUID adcId) {
		repository.findOpenByAdcIdForUpdate(adcId);
		if (repository.isReserved(adcId)) {
			throw CardNotMovableException.reserved();
		}
	}

	/** The move without those refusals, for {@link PackTransferService} and {@link CardTransferService}. */
	@Transactional(propagation = Propagation.MANDATORY)
	OwnershipRecord move(UUID adcId, UUID toCollectorId, UUID toWalletId, AcquisitionType acquisition, Instant at) {
		if (acquisition == AcquisitionType.ISSUANCE) {
			throw new IllegalArgumentException("a transfer cannot be recorded as an ISSUANCE");
		}
		OwnershipRecord current = repository.findOpenByAdcIdForUpdate(adcId)
				.orElseThrow(() -> new NoActiveOwnerException(adcId));
		current.close(OwnershipStatus.TRANSFERRED, at);
		repository.saveAndFlush(current);
		return repository.saveAndFlush(OwnershipRecord.open(adcId, toCollectorId, toWalletId, acquisition, at));
	}

	/** Ends ownership without a new owner (for example a revocation); the interval is closed, nothing is deleted. */
	@Transactional
	public OwnershipRecord closeWithoutSuccessor(UUID adcId, OwnershipStatus closedAs, Instant at) {
		// ending one card's ownership would strand the pack: nobody would hold all of it
		if (repository.isInSealedPack(adcId)) {
			throw new SealedPackAdcTransferException(adcId);
		}
		requireNotReserved(adcId);
		return end(adcId, closedAs, at);
	}

	/** The close without the sealed-pack refusal, for {@link PackVoidService}, which closes every card. */
	@Transactional(propagation = Propagation.MANDATORY)
	OwnershipRecord end(UUID adcId, OwnershipStatus closedAs, Instant at) {
		OwnershipRecord current = repository.findOpenByAdcIdForUpdate(adcId)
				.orElseThrow(() -> new NoActiveOwnerException(adcId));
		current.close(closedAs, at);
		return repository.saveAndFlush(current);
	}

	@Transactional(readOnly = true)
	public Optional<OwnershipRecord> currentOwner(UUID adcId) {
		return repository.findOpenByAdcId(adcId);
	}

	@Transactional(readOnly = true)
	public List<OwnershipRecord> history(UUID adcId) {
		return repository.findByAdcIdOrderByValidFromAscCreatedAtAsc(adcId);
	}
}
