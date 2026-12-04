package com.example.collectb.collector.service;

import java.util.UUID;

/**
 * Port to the Identity context, implemented in collectb-platform-api. Lets the Collector module ask whether a
 * user's login account is ACTIVE without reading Identity's tables. The opposite direction of
 * {@code CollectorAccountStatusPort}, which Identity calls.
 */
public interface CollectorIdentityStatusPort {

	boolean isAccountActive(UUID userId);
}
