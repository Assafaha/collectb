package com.example.collectb.collector;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.collectb.collector.model.CollectorAccountStatus;
import com.example.collectb.collector.service.CollectorService;
import com.example.collectb.identity.model.AccountStatus;
import com.example.collectb.identity.service.CollectorAccountStatusPort;

/**
 * Connects Identity's account-status changes to the Collector context without either depending on the other.
 * Mapping: ACTIVE -> ACTIVE, DELETED -> CLOSED, every other status (pending, locked, disabled, suspended)
 * -> SUSPENDED. Reactivating a user restores ACTIVE.
 */
@Component
public class CollectorAccountStatusAdapter implements CollectorAccountStatusPort {

	private final CollectorService collectorService;

	public CollectorAccountStatusAdapter(CollectorService collectorService) {
		this.collectorService = collectorService;
	}

	@Override
	public void onAccountStatusChanged(UUID userId, AccountStatus newStatus) {
		collectorService.syncAccountStatus(userId, map(newStatus));
	}

	static CollectorAccountStatus map(AccountStatus status) {
		return switch (status) {
			case ACTIVE -> CollectorAccountStatus.ACTIVE;
			case DELETED -> CollectorAccountStatus.CLOSED;
			case PENDING_VERIFICATION, LOCKED, DISABLED, SUSPENDED -> CollectorAccountStatus.SUSPENDED;
		};
	}
}
