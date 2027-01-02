package com.example.collectb.identity.service;

import java.util.Locale;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.audit.model.AuditAction;
import com.example.collectb.audit.model.AuditActor;
import com.example.collectb.audit.model.AuditEvent;
import com.example.collectb.audit.model.AuditOutcome;
import com.example.collectb.audit.model.AuditState;
import com.example.collectb.audit.service.AuditWriter;
import com.example.collectb.identity.entity.IdentityCredential;
import com.example.collectb.identity.entity.PlatformUser;
import com.example.collectb.identity.entity.Role;
import com.example.collectb.identity.entity.RoleAssignment;
import com.example.collectb.identity.model.AccountStatus;
import com.example.collectb.identity.model.ActorType;
import com.example.collectb.identity.model.CredentialProvider;
import com.example.collectb.identity.model.CredentialStatus;
import com.example.collectb.identity.model.CredentialType;
import com.example.collectb.identity.repository.IdentityCredentialRepository;
import com.example.collectb.identity.repository.PlatformUserRepository;
import com.example.collectb.identity.repository.RoleAssignmentRepository;
import com.example.collectb.identity.repository.RoleRepository;

@Service
public class PlatformUserRegistrationService {

	/** The size of platform_user.email. */
	private static final int MAX_EMAIL = 320;

	private final PlatformUserRepository platformUserRepository;
	private final IdentityCredentialRepository identityCredentialRepository;
	private final RoleRepository roleRepository;
	private final RoleAssignmentRepository roleAssignmentRepository;
	private final PasswordEncoder passwordEncoder;
	private final CollectorRegistrationPort collectorRegistrationPort;
	private final AuditWriter audit;

	public PlatformUserRegistrationService(PlatformUserRepository platformUserRepository,
			IdentityCredentialRepository identityCredentialRepository, RoleRepository roleRepository,
			RoleAssignmentRepository roleAssignmentRepository, PasswordEncoder passwordEncoder,
			CollectorRegistrationPort collectorRegistrationPort, AuditWriter audit) {
		this.audit = audit;
		this.platformUserRepository = platformUserRepository;
		this.identityCredentialRepository = identityCredentialRepository;
		this.roleRepository = roleRepository;
		this.roleAssignmentRepository = roleAssignmentRepository;
		this.passwordEncoder = passwordEncoder;
		this.collectorRegistrationPort = collectorRegistrationPort;
	}

	@Transactional
	public PlatformUser registerCollector(PlatformUserRegistrationRequest request) {
		String email = normalizeEmail(request.email());
		if (request.displayName() == null || request.displayName().isBlank()) {
			throw new IllegalArgumentException("displayName is required");
		}
		if (request.password() == null || request.password().isBlank()) {
			throw new IllegalArgumentException("password is required");
		}
		if (platformUserRepository.findByEmail(email).isPresent()) {
			throw new IllegalStateException("A user with email " + email + " already exists");
		}

		PlatformUser user = new PlatformUser(email, request.displayName(), ActorType.COLLECTOR, AccountStatus.ACTIVE);
		PlatformUser savedUser = platformUserRepository.save(user);

		IdentityCredential credential = new IdentityCredential(savedUser.getUserId(), CredentialProvider.LOCAL,
				CredentialType.PASSWORD, CredentialStatus.ACTIVE);
		credential.setPasswordHash(passwordEncoder.encode(request.password()));
		credential.setPasswordAlgorithm("argon2id");
		credential.setMfaEnabled(false);
		identityCredentialRepository.save(credential);

		Role collectorRole = roleRepository.findByRoleName("COLLECTOR")
				.orElseThrow(() -> new IllegalStateException("COLLECTOR role is missing from the identity seed data"));
		RoleAssignment assignment = new RoleAssignment(savedUser.getUserId(), collectorRole.getRoleId(),
				"COLLECTOR", null, "ACTIVE", savedUser.getUserId());
		roleAssignmentRepository.save(assignment);

		// Runs last, inside this transaction: a failure rolls back the user, credential and role assignment.
		collectorRegistrationPort.onCollectorRegistered(savedUser.getUserId(), savedUser.getDisplayName());
		audit.record(AuditEvent
				.of(AuditAction.USER_CREATED, AuditOutcome.SUCCESS, AuditActor.user(savedUser.getUserId()))
				.on("USER", savedUser.getUserId()).changed(null, AuditState.of("actorType", ActorType.COLLECTOR.name())
						.and("status", savedUser.getAccountStatus().name()).and("role", collectorRole.getRoleName())));

		return savedUser;
	}

	/** The one form an address is stored in. Sign-in refuses what this refuses, so no account is made that cannot be used. */
	static String normalizeEmail(String email) {
		if (email == null || email.isBlank()) {
			throw new IllegalArgumentException("email is required");
		}
		String normalized = email.trim().toLowerCase(Locale.ROOT); // first: it can make the address longer
		if (!normalized.contains("@") || normalized.length() > MAX_EMAIL
				|| normalized.chars().anyMatch(Character::isISOControl)) {
			throw new IllegalArgumentException("email must be valid");
		}
		return normalized;
	}
}
