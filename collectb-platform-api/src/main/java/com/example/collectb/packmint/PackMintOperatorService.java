package com.example.collectb.packmint;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

import com.example.collectb.adc.service.PackMintConflictException;
import com.example.collectb.adc.service.PackMintNotFoundException;
import com.example.collectb.adc.service.PackMintService;
import com.example.collectb.blockchain.service.BlockchainPort;

/**
 * What an administrator can do about a pack mint that cannot finish (PK-34d): retry it, or release it so the pack can
 * be refunded. Each action that changes something is recorded with the administrator and the reason.
 */
@Service
@ConditionalOnProperty(name = "collectb.pack-mint.enabled", havingValue = "true")
public class PackMintOperatorService {

	private static final Logger log = LoggerFactory.getLogger(PackMintOperatorService.class);

	private final PackMintService mints;
	private final BlockchainPort blockchain;

	public PackMintOperatorService(PackMintService mints, BlockchainPort blockchain) {
		this.mints = mints;
		this.blockchain = blockchain;
	}

	/** @return the attempt that will run: the same one if it was still open, otherwise a new one */
	@PreAuthorize("hasAuthority('PACK_MINT:OPERATE') and @refundStepUpPolicy.hasRecentStepUp(authentication)")
	public int retry(UUID packId, int attempt, UUID userId, String reason) {
		try {
			int next = mints.retry(packId, attempt, userId, reason);
			log.info("Pack mint retry pack={} attempt={} next={} by={}", packId, attempt, next, userId);
			return next;
		}
		catch (PackMintConflictException | PackMintNotFoundException ex) {
			log.warn("Pack mint retry refused pack={} attempt={} by={}", packId, attempt, userId);
			throw ex;
		}
	}

	/**
	 * Checks the attempt and records the request, fences its key with no transaction open, and only then ends the attempt. A crash after the
	 * fence is finished by the next mint run or by repeating the call.
	 */
	@PreAuthorize("hasAuthority('PACK_MINT:OPERATE') and @refundStepUpPolicy.hasRecentStepUp(authentication)")
	public void release(UUID packId, int attempt, UUID userId, String reason) {
		try {
			PackMintService.Releasable releasable = mints.requestRelease(packId, attempt, userId, reason);
			if (!releasable.cards().isEmpty() && !blockchain.fenceMintKey(releasable.key(), releasable.cards())) {
				throw new PackMintConflictException(
						"A mint of these cards was already registered for the chain and may still produce a token. Retry it instead.");
			}
			mints.release(packId, attempt);
			log.info("Pack mint released pack={} attempt={} by={}", packId, attempt, userId);
		}
		catch (PackMintConflictException | PackMintNotFoundException ex) {
			log.warn("Pack mint release refused pack={} attempt={} by={}", packId, attempt, userId);
			throw ex;
		}
	}
}
