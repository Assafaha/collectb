package com.example.collectb.identity.service;

import java.util.UUID;

/**
 * Port called by {@link PlatformUserRegistrationService} when a collector registers, so the
 * Collector context can create the collector profile. Implemented in collectb-platform-api. The
 * call joins the registration transaction: any exception rolls back the whole registration.
 */
public interface CollectorRegistrationPort {

	void onCollectorRegistered(UUID userId, String displayName);

	/**
	 * Called by {@link RoleAssignmentAdminService} when an existing user is granted the COLLECTOR role after
	 * registration. Creates the profile if missing (idempotent); also joins the caller's transaction.
	 */
	void onCollectorRoleGranted(UUID userId, String displayName);
}
