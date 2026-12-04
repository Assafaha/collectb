package com.example.collectb.identity.service;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.identity.model.AccountStatus;
import com.example.collectb.identity.repository.PlatformUserRepository;

/**
 * Internal, unauthenticated status lookup for other contexts (through platform-api adapters). It exposes only
 * whether a login account is ACTIVE, never user data. Not for use from web controllers.
 */
@Service
public class PlatformUserStatusService {

	private final PlatformUserRepository platformUserRepository;

	public PlatformUserStatusService(PlatformUserRepository platformUserRepository) {
		this.platformUserRepository = platformUserRepository;
	}

	@Transactional(readOnly = true)
	public boolean isAccountActive(UUID userId) {
		return platformUserRepository.findById(userId)
				.map(user -> user.getAccountStatus() == AccountStatus.ACTIVE).orElse(false);
	}
}
