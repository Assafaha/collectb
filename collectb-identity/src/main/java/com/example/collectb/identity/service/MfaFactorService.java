package com.example.collectb.identity.service;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.audit.model.AuditAction;
import com.example.collectb.audit.model.AuditActor;
import com.example.collectb.audit.model.AuditEvent;
import com.example.collectb.audit.model.AuditOutcome;
import com.example.collectb.audit.service.AuditWriter;
import com.example.collectb.outbox.service.OutboxWriter;

/**
 * Authenticator-app (TOTP) factor of a user, M-01 of D-09: enrollment, verification, recovery codes and disabling, on
 * the user's {@code identity_credential} row of type MFA_FACTOR and the {@code mfa_recovery_code} table. The secret is
 * sealed at rest, shown once at enrollment and never logged. A user's calls are serialised on the user row.
 *
 * <p>A wrong code is counted and answers INVALID; the fifth in a row locks the factor, during which a correct code also
 * answers LOCKED. The first lock lasts 15 minutes and each further one, until a code is accepted, twice as long, up to
 * 24 hours. A lock and the use of a recovery code are recorded as outbox events (M-07). A code, and each recovery code, is accepted once. Callers answer INVALID and LOCKED
 * the same way, so the answer does not say which.
 *
 * <p>Verification returns a result instead of throwing so that the count of failures is committed with the answer.
 */
@Service
public class MfaFactorService {

	private static final Logger log = LoggerFactory.getLogger(MfaFactorService.class);

	public enum Verification { OK, INVALID, LOCKED, NOT_ENROLLED }

	public record Status(boolean enrolled, String factorType, int recoveryCodesRemaining) {
	}

	/** Shown once, to the user who enrolls. */
	public record Enrollment(String secretBase32, String otpauthUri) {
	}

	public record Confirmation(Verification result, List<String> recoveryCodes) {
	}

	private record Factor(UUID credentialId, String status, String sealedSecret, Long lastUsedStep, int failedAttempts,
			int lockCount, boolean locked) {
	}

	static final int MAX_FAILURES = 5;
	static final int LOCK_MINUTES = 15;
	static final int MAX_LOCK_MINUTES = 24 * 60;
	static final int RECOVERY_CODES = 10;
	private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
	private static final String ISSUER = "Collectb";

	private final JdbcClient jdbc;
	private final MfaSecretCipher cipher;
	private final PasswordEncoder passwordEncoder;
	private final SecureRandom random = new SecureRandom();

	private final OutboxWriter outbox;
	private final AuditWriter audit;

	public MfaFactorService(JdbcClient jdbc, MfaSecretCipher cipher, PasswordEncoder passwordEncoder,
			OutboxWriter outbox, AuditWriter audit) {
		this.audit = audit;
		this.outbox = outbox;
		this.jdbc = jdbc;
		this.cipher = cipher;
		this.passwordEncoder = passwordEncoder;
	}

	@Transactional(readOnly = true)
	public Status status(UUID userId) {
		boolean active = Boolean.TRUE.equals(jdbc.sql("""
				SELECT EXISTS (SELECT 1 FROM identity_credential WHERE user_id = :u AND credential_type = 'MFA_FACTOR'
				               AND mfa_factor_type = 'TOTP' AND status = 'ACTIVE')
				""").param("u", userId).query(Boolean.class).single());
		int remaining = jdbc.sql("SELECT count(*) FROM mfa_recovery_code WHERE user_id = :u AND used_at IS NULL")
				.param("u", userId).query(Integer.class).single();
		return new Status(active, active ? "TOTP" : null, active ? remaining : 0);
	}

	/** True when the user has an active authenticator. */
	@Transactional(readOnly = true)
	public boolean isEnrolled(UUID userId) {
		return status(userId).enrolled();
	}

	/** Starts enrollment with a new secret; a pending enrollment, or a disabled one, is replaced. */
	@Transactional
	public Enrollment beginEnrollment(UUID userId) {
		String email = lockUser(userId);
		Optional<Factor> existing = factor(userId);
		if (existing.isPresent() && existing.get().status().equals("ACTIVE")) {
			throw new MfaAlreadyEnrolledException();
		}
		byte[] secret = TotpGenerator.newSecret();
		if (existing.isPresent()) {
			jdbc.sql("""
					UPDATE identity_credential SET status = 'PENDING_VERIFICATION', mfa_enabled = false,
					       secret_ciphertext = :s, secret_key_id = :k, last_used_step = NULL, failed_attempts = 0,
					       locked_until = NULL, revoked_at = NULL, revoked_reason = NULL, version = version + 1,
					       updated_at = now()
					WHERE credential_id = :id
					""").param("s", cipher.seal(existing.get().credentialId(), userId, secret)).param("k", cipher.keyId())
					.param("id", existing.get().credentialId()).update();
		}
		else {
			UUID id = UUID.randomUUID();
			jdbc.sql("""
					INSERT INTO identity_credential (credential_id, user_id, provider, credential_type, mfa_factor_type,
					       mfa_enabled, status, secret_ciphertext, secret_key_id)
					VALUES (:id, :u, 'LOCAL', 'MFA_FACTOR', 'TOTP', false, 'PENDING_VERIFICATION', :s, :k)
					""").param("id", id).param("u", userId).param("s", cipher.seal(id, userId, secret))
					.param("k", cipher.keyId()).update();
		}
		String base32 = TotpGenerator.base32(secret);
		String label = urlEncode(ISSUER + ":" + email);
		return new Enrollment(base32, "otpauth://totp/" + label + "?secret=" + base32 + "&issuer=" + urlEncode(ISSUER)
				+ "&algorithm=SHA1&digits=" + TotpGenerator.DIGITS + "&period=" + TotpGenerator.PERIOD_SECONDS);
	}

	/** Activates the pending factor with a code from the app, and returns the recovery codes, once. */
	@Transactional
	public Confirmation confirmEnrollment(UUID userId, String code) {
		lockUser(userId);
		Optional<Factor> factor = factor(userId).filter(f -> f.status().equals("PENDING_VERIFICATION"));
		if (factor.isEmpty()) {
			return new Confirmation(Verification.NOT_ENROLLED, List.of());
		}
		Verification result = check(factor.get(), userId, code, false);
		if (result != Verification.OK) {
			return new Confirmation(result, List.of());
		}
		jdbc.sql("""
				UPDATE identity_credential SET status = 'ACTIVE', mfa_enabled = true, version = version + 1,
				       updated_at = now()
				WHERE credential_id = :id
				""").param("id", factor.get().credentialId()).update();
		setPasswordFlag(userId, true);
		record(AuditAction.MFA_ENROLLED, AuditOutcome.SUCCESS, userId);
		return new Confirmation(Verification.OK, replaceRecoveryCodes(userId));
	}

	/**
	 * Checks a code from the app, or a recovery code, for the user's active factor. This is the one place the second
	 * factor is verified (M-02 calls it).
	 */
	@Transactional
	public Verification verify(UUID userId, String code) {
		lockUser(userId);
		Optional<Factor> factor = factor(userId).filter(f -> f.status().equals("ACTIVE"));
		return factor.isEmpty() ? Verification.NOT_ENROLLED : check(factor.get(), userId, code, true);
	}

	@Transactional
	public List<String> regenerateRecoveryCodes(UUID userId) {
		lockUser(userId);
		if (factor(userId).filter(f -> f.status().equals("ACTIVE")).isEmpty()) {
			throw new MfaNotEnrolledException();
		}
		record(AuditAction.RECOVERY_CODES_REPLACED, AuditOutcome.SUCCESS, userId);
		return replaceRecoveryCodes(userId);
	}

	/** Turns the factor off: the secret and the recovery codes are deleted. */
	@Transactional
	public void disable(UUID userId) {
		lockUser(userId);
		factor(userId).ifPresent(f -> {
			jdbc.sql("""
					UPDATE identity_credential SET status = 'REVOKED', mfa_enabled = false, secret_ciphertext = NULL,
					       secret_key_id = NULL, revoked_at = now(), revoked_reason = 'disabled by the user',
					       version = version + 1, updated_at = now()
					WHERE credential_id = :id
					""").param("id", f.credentialId()).update();
			jdbc.sql("DELETE FROM mfa_recovery_code WHERE user_id = :u").param("u", userId).update();
			setPasswordFlag(userId, false);
			if (f.status().equals("ACTIVE")) { // not for a setup that was never confirmed, or a second time
				record(AuditAction.MFA_DISABLED, AuditOutcome.SUCCESS, userId);
			}
		});
	}

	// ---- internals ----

	private Verification check(Factor factor, UUID userId, String code, boolean allowRecovery) {
		if (factor.locked()) {
			record(AuditAction.MFA_FAILED, AuditOutcome.FAILURE, userId);
			return Verification.LOCKED;
		}
		String submitted = code == null ? "" : code.trim();
		boolean totp = submitted.matches("[0-9]{6}") && acceptTotp(factor, userId, submitted);
		boolean recovery = !totp && allowRecovery && acceptRecoveryCode(userId, submitted);
		if (totp || recovery) {
			jdbc.sql("UPDATE identity_credential SET failed_attempts = 0, lock_count = 0, locked_until = NULL, "
					+ "last_used_at = now() WHERE credential_id = :id").param("id", factor.credentialId()).update();
			if (recovery) {
				int left = jdbc.sql("SELECT count(*) FROM mfa_recovery_code WHERE user_id = :u AND used_at IS NULL")
						.param("u", userId).query(Integer.class).single();
				log.warn("Recovery code used userId={} remaining={}", userId, left);
				outbox.append(MfaEvents.RECOVERY_CODE_USED, userId, new MfaEvents.RecoveryCodeUsed(userId, left));
				record(AuditAction.RECOVERY_CODE_USED, AuditOutcome.SUCCESS, userId);
			}
			else if (factor.status().equals("ACTIVE")) { // confirming an enrollment is recorded as that
				record(AuditAction.MFA_SUCCEEDED, AuditOutcome.SUCCESS, userId);
			}
			return Verification.OK;
		}
		boolean lock = factor.failedAttempts() + 1 >= MAX_FAILURES;
		int minutes = (int) Math.min(MAX_LOCK_MINUTES, (long) LOCK_MINUTES << Math.min(factor.lockCount(), 20));
		jdbc.sql("""
				UPDATE identity_credential SET failed_attempts = :n,
				       lock_count = lock_count + CASE WHEN :lock THEN 1 ELSE 0 END,
				       locked_until = CASE WHEN :lock THEN now() + (:minutes * interval '1 minute') ELSE locked_until END
				WHERE credential_id = :id
				""").param("n", lock ? 0 : factor.failedAttempts() + 1).param("lock", lock).param("minutes", minutes)
				.param("id", factor.credentialId()).update();
		// a pending enrollment can be restarted at will, so only the lock of an active factor is an event
		if (lock && factor.status().equals("ACTIVE")) {
			log.warn("Second factor locked userId={} lockCount={} minutes={}", userId, factor.lockCount() + 1, minutes);
			outbox.append(MfaEvents.FACTOR_LOCKED, userId,
					new MfaEvents.FactorLocked(userId, factor.lockCount() + 1, minutes));
		}
		record(AuditAction.MFA_FAILED, AuditOutcome.FAILURE, userId);
		return Verification.INVALID;
	}

	/** Commits with the answer. Every call here is about the user's own factor. */
	private void record(AuditAction action, AuditOutcome outcome, UUID userId) {
		audit.record(AuditEvent.of(action, outcome, AuditActor.user(userId)).on("USER", userId));
	}

	private boolean acceptTotp(Factor factor, UUID userId, String code) {
		byte[] secret = cipher.open(factor.credentialId(), userId, factor.sealedSecret());
		var step = TotpGenerator.matchingStep(secret, code, TotpGenerator.stepAt(Instant.now()), factor.lastUsedStep());
		return step.isPresent() && jdbc.sql("""
				UPDATE identity_credential SET last_used_step = :step
				WHERE credential_id = :id AND (last_used_step IS NULL OR last_used_step < :step)
				""").param("step", step.getAsLong()).param("id", factor.credentialId()).update() == 1;
	}

	private boolean acceptRecoveryCode(UUID userId, String submitted) {
		String normalised = submitted.toUpperCase(java.util.Locale.ROOT).replaceAll("[-\\s]", "");
		if (!normalised.matches("[A-Z2-9]{12}")) {
			return false;
		}
		var codes = jdbc.sql("SELECT code_id, code_hash FROM mfa_recovery_code WHERE user_id = :u AND used_at IS NULL")
				.param("u", userId).query((rs, n) -> new String[] { rs.getString(1), rs.getString(2) }).list();
		for (String[] stored : codes) {
			if (passwordEncoder.matches(normalised, stored[1])) {
				return jdbc.sql("UPDATE mfa_recovery_code SET used_at = now() WHERE code_id = :id AND used_at IS NULL")
						.param("id", UUID.fromString(stored[0])).update() == 1;
			}
		}
		return false;
	}

	private List<String> replaceRecoveryCodes(UUID userId) {
		jdbc.sql("DELETE FROM mfa_recovery_code WHERE user_id = :u").param("u", userId).update();
		List<String> shown = new ArrayList<>();
		for (int i = 0; i < RECOVERY_CODES; i++) {
			StringBuilder code = new StringBuilder();
			for (int c = 0; c < 12; c++) {
				code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
			}
			jdbc.sql("INSERT INTO mfa_recovery_code (user_id, code_hash) VALUES (:u, :h)").param("u", userId)
					.param("h", passwordEncoder.encode(code.toString())).update();
			shown.add(code.substring(0, 4) + "-" + code.substring(4, 8) + "-" + code.substring(8));
		}
		return shown;
	}

	private void setPasswordFlag(UUID userId, boolean enabled) {
		jdbc.sql("UPDATE identity_credential SET mfa_enabled = :v, version = version + 1 WHERE user_id = :u "
				+ "AND credential_type = 'PASSWORD'").param("v", enabled).param("u", userId).update();
	}

	private Optional<Factor> factor(UUID userId) {
		return jdbc.sql("""
				SELECT credential_id, status, secret_ciphertext, last_used_step, failed_attempts,
				       lock_count, coalesce(locked_until > now(), false)
				FROM identity_credential
				WHERE user_id = :u AND credential_type = 'MFA_FACTOR' AND mfa_factor_type = 'TOTP' FOR UPDATE
				""").param("u", userId).query((rs, n) -> new Factor(rs.getObject(1, UUID.class), rs.getString(2),
				rs.getString(3), (Long) rs.getObject(4), rs.getInt(5), rs.getInt(6), rs.getBoolean(7))).optional();
	}

	/** Serialises one user's calls; returns the email. */
	private String lockUser(UUID userId) {
		return jdbc.sql("SELECT email FROM platform_user WHERE user_id = :u FOR UPDATE").param("u", userId)
				.query(String.class).optional().orElseThrow(() -> new IllegalStateException("No such user"));
	}

	private static String urlEncode(String value) {
		return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
	}
}
