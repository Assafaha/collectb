package com.example.collectb.identity.service;

import java.util.UUID;

import com.example.collectb.identity.model.AccountStatus;

/**
 * Port called by {@link RoleAssignmentAdminService} when a user's account status actually changes, so the
 * Collector context can keep the collector profile in step (suspend, close or restore it). Implemented in
 * collectb-platform-api. The call joins the caller's transaction: any exception rolls back the status change.
 * A user without a collector profile is ignored.
 */
public interface CollectorAccountStatusPort {

	void onAccountStatusChanged(UUID userId, AccountStatus newStatus);
}
