package com.example.collectb.audit;

import java.util.UUID;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import com.example.collectb.audit.model.AuditAction;
import com.example.collectb.audit.model.AuditEvent;
import com.example.collectb.audit.model.AuditOutcome;
import com.example.collectb.audit.model.AuditState;
import com.example.collectb.audit.service.AuditWriter;
import com.example.collectb.identity.security.AuditActors;

/**
 * Records that platform staff open the personal data of users (E-04) or the audit log (E-05). Call it before the data is read and outside a
 * transaction: what cannot be recorded is not shown. Somebody who reads their own data, or a brand admin who reads
 * their own team, is not recorded.
 */
@Component
public class PrivilegedReads {

	private final AuditWriter audit;

	PrivilegedReads(AuditWriter audit) {
		this.audit = audit;
	}

	/** Everybody. */
	public void allUsers(Authentication reader) {
		record(null, null, reader);
	}

	public void user(UUID userId, Authentication reader) {
		if (!AuditActors.of(reader).equals(com.example.collectb.audit.model.AuditActor.user(userId))) {
			record(userId, null, reader);
		}
	}

	public void usersOfBrand(UUID brandId, Authentication reader) {
		record(null, brandId, reader);
	}

	/** The audit log itself, whatever the reader's other permissions: one entry, or a search with what was looked for. */
	public void auditLog(UUID entryId, AuditState searched, Authentication reader) {
		audit.recordAlone(AuditEvent.of(AuditAction.PRIVILEGED_READ, AuditOutcome.SUCCESS, AuditActors.of(reader))
				.on("AUDIT_EVENT", entryId).changed(null, searched));
	}

	private void record(UUID userId, UUID brandId, Authentication reader) {
		if (reader.getAuthorities().stream().anyMatch(a -> "PLATFORM_IDENTITY:MANAGE".equals(a.getAuthority()))) {
			audit.recordAlone(AuditEvent
					.of(AuditAction.PRIVILEGED_READ, AuditOutcome.SUCCESS, AuditActors.of(reader))
					.on("USER", userId).inBrand(brandId));
		}
	}
}
