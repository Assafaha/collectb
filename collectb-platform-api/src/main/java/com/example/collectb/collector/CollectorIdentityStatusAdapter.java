package com.example.collectb.collector;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.collectb.collector.service.CollectorIdentityStatusPort;
import com.example.collectb.identity.service.PlatformUserStatusService;

/** Lets the Collector context ask Identity whether a user's login account is ACTIVE. */
@Component
public class CollectorIdentityStatusAdapter implements CollectorIdentityStatusPort {

	private final PlatformUserStatusService platformUserStatusService;

	public CollectorIdentityStatusAdapter(PlatformUserStatusService platformUserStatusService) {
		this.platformUserStatusService = platformUserStatusService;
	}

	@Override
	public boolean isAccountActive(UUID userId) {
		return platformUserStatusService.isAccountActive(userId);
	}
}
