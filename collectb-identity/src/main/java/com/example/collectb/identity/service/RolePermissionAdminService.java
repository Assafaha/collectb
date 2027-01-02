package com.example.collectb.identity.service;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.audit.model.AuditAction;
import com.example.collectb.audit.model.AuditEvent;
import com.example.collectb.audit.model.AuditOutcome;
import com.example.collectb.audit.model.AuditState;
import com.example.collectb.audit.service.AuditWriter;
import com.example.collectb.identity.entity.Permission;
import com.example.collectb.identity.entity.Role;
import com.example.collectb.identity.entity.RolePermission;
import com.example.collectb.identity.repository.PermissionRepository;
import com.example.collectb.identity.repository.RolePermissionRepository;
import com.example.collectb.identity.repository.RoleRepository;
import com.example.collectb.identity.security.AuditActors;

/**
 * Role catalog viewing and role-to-permission mapping ({@code role_permission}). Viewing roles is
 * open to {@code PLATFORM_ADMIN} and {@code BRAND_EDITOR}; reading and changing which permissions
 * a role grants requires {@code PLATFORM_IDENTITY:MANAGE}.
 */
@Service
public class RolePermissionAdminService {

	private static final Logger log = LoggerFactory.getLogger(RolePermissionAdminService.class);

	private static final String PLATFORM_ADMIN_ROLE = "PLATFORM_ADMIN";
	private static final String IDENTITY_MANAGE_KEY = "PLATFORM_IDENTITY:MANAGE";
	private static final String AUDIT_READ_KEY = "AUDIT_EVENT:READ";
	/** The types of role that may have a permission of the platform, and those that may have one over all brands. */
	private static final Set<String> PLATFORM_ONLY = Set.of("PLATFORM");
	private static final Set<String> STAFF = Set.of("PLATFORM", "SUPPORT", "COMPLIANCE", "SERVICE");
	/** They act on all brands or collectors without a name that says so. A new one like them belongs here too. */
	private static final Set<String> OVER_ALL_BRANDS = Set.of("PAYOUT:RUN", "PACK_SALE:REFUND", "PACK_MINT:OPERATE",
			"PURCHASE_RESTRICTION:MANAGE", "SUPPORT_USER:VIEW", "COMPLIANCE_AUDIT:VIEW", "SERVICE_API:INVOKE");
	private static final java.util.regex.Pattern ROLE_IDENTIFIER = java.util.regex.Pattern.compile("[A-Z][A-Z0-9_]{1,29}");

	/** The form every check is written in. The length is what an audit entry can hold. */
	private static final java.util.regex.Pattern PERMISSION_KEY = java.util.regex.Pattern
			.compile("(?=.{3,64}$)[A-Z][A-Z0-9_]*:[A-Z][A-Z0-9_]*");

	private final RoleRepository roleRepository;
	private final PermissionRepository permissionRepository;
	private final RolePermissionRepository rolePermissionRepository;
	private final AuditWriter audit;

	public RolePermissionAdminService(RoleRepository roleRepository, PermissionRepository permissionRepository,
			RolePermissionRepository rolePermissionRepository, AuditWriter audit) {
		this.audit = audit;
		this.roleRepository = roleRepository;
		this.permissionRepository = permissionRepository;
		this.rolePermissionRepository = rolePermissionRepository;
	}

	@PreAuthorize("hasAuthority('PLATFORM_IDENTITY:MANAGE') or hasRole('BRAND_EDITOR')")
	@Transactional(readOnly = true)
	public List<Role> listRoles() {
		return roleRepository.findAll();
	}

	@PreAuthorize("hasAuthority('PLATFORM_IDENTITY:MANAGE')")
	@Transactional(readOnly = true)
	public List<Permission> listPermissions() {
		return permissionRepository.findAll();
	}

	/** Creates a new role in the catalog - platform admin only. The role starts with no permissions
	 *  (grant them via {@link #grantPermission}); {@code roleType} is the scope_type its
	 *  assignments will carry, so it must be an upper-case identifier. */
	@PreAuthorize("hasAuthority('PLATFORM_IDENTITY:MANAGE') and @adminStepUpPolicy.hasRecentStepUp(authentication)")
	@Transactional
	public Role createRole(String roleName, String roleType, String description, boolean privileged) {
		String name = requireNonBlank(roleName, "roleName");
		String type = requireNonBlank(roleType, "roleType");
		if (!ROLE_IDENTIFIER.matcher(name).matches()) {
			throw new IllegalArgumentException("roleName must be 2-30 upper-case letters, digits or underscores");
		}
		if (!ROLE_IDENTIFIER.matcher(type).matches()) {
			throw new IllegalArgumentException("roleType must be 2-30 upper-case letters, digits or underscores");
		}
		if (roleRepository.findByRoleName(name).isPresent()) {
			throw new IllegalStateException("A role named " + name + " already exists");
		}
		Role saved = roleRepository.save(new Role(name, description == null || description.isBlank() ? null : description.trim(),
				type, privileged));
		record("ROLE", saved.getRoleId(), null, AuditState.of("role", name).and("roleType", type)
				.and("privileged", String.valueOf(privileged)));
		log.info("Created role name={} type={} privileged={}", name, type, privileged);
		return saved;
	}

	/** Creates a brand-new permission in the catalog - platform admin only. */
	@PreAuthorize("hasAuthority('PLATFORM_IDENTITY:MANAGE') and @adminStepUpPolicy.hasRecentStepUp(authentication)")
	@Transactional
	public Permission createPermission(String permissionKey, String resourceType, String action, String description) {
		String key = requirePermissionKey(permissionKey);
		requireNonBlank(resourceType, "resourceType");
		requireNonBlank(action, "action");
		if (permissionRepository.findByPermissionKey(key).isPresent()) {
			throw new IllegalStateException("A permission with key " + key + " already exists");
		}
		Permission permission = new Permission(key, resourceType, action, description);
		Permission saved = permissionRepository.save(permission);
		record("PERMISSION", saved.getPermissionId(), null, AuditState.of("permission", key));
		log.info("Created permission key={}", key);
		return saved;
	}

	/** Edits an existing permission's fields - platform admin only. Renaming
	 *  {@code PLATFORM_IDENTITY:MANAGE} itself is refused, since every {@code @PreAuthorize}
	 *  check gating this very CRUD (and all of role/role_assignment administration) is hardcoded
	 *  against that literal key - renaming it here would silently lock every platform admin out. */
	@PreAuthorize("hasAuthority('PLATFORM_IDENTITY:MANAGE') and @adminStepUpPolicy.hasRecentStepUp(authentication)")
	@Transactional
	public Permission updatePermission(UUID permissionId, String permissionKey, String resourceType, String action,
			String description) {
		Permission permission = requirePermission(permissionId);
		String key = requirePermissionKey(permissionKey);
		requireNonBlank(resourceType, "resourceType");
		requireNonBlank(action, "action");
		if (IDENTITY_MANAGE_KEY.equals(permission.getPermissionKey()) && !IDENTITY_MANAGE_KEY.equals(key)) {
			throw new IllegalStateException("Cannot rename " + IDENTITY_MANAGE_KEY + " (every admin check depends on this exact key)");
		}
		permissionRepository.findByPermissionKey(key)
				.filter(existing -> !existing.getPermissionId().equals(permissionId))
				.ifPresent(existing -> {
					throw new IllegalStateException("A permission with key " + key + " already exists");
				});
		if (!key.equals(permission.getPermissionKey())) {
			// changes what every role with this permission may do
			if (typesFor(key).isPresent() || typesFor(permission.getPermissionKey()).isPresent()) {
				// a role of a brand may already hold it, and the checks in the code depend on the exact key
				throw new IllegalStateException("Cannot rename " + permission.getPermissionKey() + " to " + key
						+ " (one of them applies to all brands)");
			}
			record("PERMISSION", permissionId, AuditState.of("permission", permission.getPermissionKey()),
					AuditState.of("permission", key));
		}
		permission.setPermissionKey(key);
		permission.setResourceType(resourceType);
		permission.setAction(action);
		permission.setDescription(description);
		log.info("Updated permission id={} key={}", permissionId, key);
		return permissionRepository.save(permission);
	}

	/** Deletes a permission from the catalog - platform admin only. Refuses to delete one that is
	 *  still granted to any role (clear it from every role first via {@link #revokePermission}),
	 *  and refuses to ever delete {@code PLATFORM_IDENTITY:MANAGE} itself (would lock out every
	 *  platform admin, including the ability to recreate it). */
	@PreAuthorize("hasAuthority('PLATFORM_IDENTITY:MANAGE') and @adminStepUpPolicy.hasRecentStepUp(authentication)")
	@Transactional
	public void deletePermission(UUID permissionId) {
		Permission permission = requirePermission(permissionId);
		if (IDENTITY_MANAGE_KEY.equals(permission.getPermissionKey())) {
			throw new IllegalStateException("Cannot delete " + IDENTITY_MANAGE_KEY + " (would lock out all administrators)");
		}
		if (rolePermissionRepository.existsByPermissionId(permissionId)) {
			throw new IllegalStateException(
					"Permission " + permission.getPermissionKey() + " is still granted to one or more roles - revoke it from them first");
		}
		permissionRepository.delete(permission);
		record("PERMISSION", permissionId, AuditState.of("permission", permission.getPermissionKey()), null);
		log.info("Deleted permission id={} key={}", permissionId, permission.getPermissionKey());
	}

	private static String requireNonBlank(String value, String fieldName) {
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException(fieldName + " is required");
		}
		return value.trim();
	}

	/** Ids of the permissions currently granted to {@code roleId}. */
	@PreAuthorize("hasAuthority('PLATFORM_IDENTITY:MANAGE')")
	@Transactional(readOnly = true)
	public Set<UUID> listPermissionIdsForRole(UUID roleId) {
		requireRole(roleId);
		return rolePermissionRepository.findByRoleId(roleId).stream()
				.map(RolePermission::getPermissionId)
				.collect(Collectors.toSet());
	}

	@PreAuthorize("hasAuthority('PLATFORM_IDENTITY:MANAGE') and @adminStepUpPolicy.hasRecentStepUp(authentication)")
	@Transactional
	public void grantPermission(UUID roleId, UUID permissionId) {
		Role role = requireRole(roleId);
		Permission permission = requirePermission(permissionId);
		if (rolePermissionRepository.existsByRoleIdAndPermissionId(roleId, permissionId)) {
			return;
		}
		typesFor(permission.getPermissionKey()).filter(types -> !types.contains(role.getRoleType())).ifPresent(types -> {
			throw new IllegalStateException(permission.getPermissionKey() + " applies to all brands, so only a role of type "
					+ String.join(", ", new TreeSet<>(types)) + " can have it; " + role.getRoleName() + " is of type "
					+ role.getRoleType());
		});
		rolePermissionRepository.save(new RolePermission(roleId, permissionId));
		record("ROLE", roleId, null, grantState(role, permission));
		log.info("Granted permission {} to role {}", permissionId, roleId);
	}

	@PreAuthorize("hasAuthority('PLATFORM_IDENTITY:MANAGE') and @adminStepUpPolicy.hasRecentStepUp(authentication)")
	@Transactional
	public void revokePermission(UUID roleId, UUID permissionId) {
		Role role = requireRole(roleId);
		Permission permission = requirePermission(permissionId);
		if (PLATFORM_ADMIN_ROLE.equals(role.getRoleName()) && IDENTITY_MANAGE_KEY.equals(permission.getPermissionKey())) {
			throw new IllegalStateException(
					"Cannot remove " + IDENTITY_MANAGE_KEY + " from " + PLATFORM_ADMIN_ROLE + " (would lock out all administrators)");
		}
		if (rolePermissionRepository.existsByRoleIdAndPermissionId(roleId, permissionId)) {
			record("ROLE", roleId, grantState(role, permission), null);
		}
		rolePermissionRepository.deleteByRoleIdAndPermissionId(roleId, permissionId);
		log.info("Revoked permission {} from role {}", permissionId, roleId);
	}

	/** The one permission that was added to or taken from the role. */
	private static AuditState grantState(Role role, Permission permission) {
		return AuditState.of("role", role.getRoleName()).and("permission", permission.getPermissionKey());
	}

	private void record(String objectType, UUID objectId, AuditState before, AuditState after) {
		audit.record(AuditEvent.of(AuditAction.ROLE_PERMISSIONS_CHANGED, AuditOutcome.SUCCESS, AuditActors.current())
				.on(objectType, objectId).changed(before, after));
	}

	/**
	 * Permissions that reach over all brands. Their checks do not ask which role the permission came from, so on a brand
	 * role they would open the platform to its holders (SEC-08, SEC-11). Gives the types of role that may have the
	 * permission, or nothing when any role may.
	 */
	private static Optional<Set<String>> typesFor(String key) {
		if (key.startsWith("PLATFORM_") || AUDIT_READ_KEY.equals(key)) {
			return Optional.of(PLATFORM_ONLY);
		}
		return key.endsWith("_ANY") || OVER_ALL_BRANDS.contains(key) ? Optional.of(STAFF) : Optional.empty();
	}

	private static String requirePermissionKey(String value) {
		String key = requireNonBlank(value, "permissionKey");
		if (!PERMISSION_KEY.matcher(key).matches()) {
			throw new IllegalArgumentException("permissionKey must look like RESOURCE:ACTION, in upper-case letters, "
					+ "digits and underscores, at most 64 characters");
		}
		return key;
	}

	private Role requireRole(UUID roleId) {
		return roleRepository.findById(roleId)
				.orElseThrow(() -> new IllegalArgumentException("No role with id " + roleId));
	}

	private Permission requirePermission(UUID permissionId) {
		return permissionRepository.findById(permissionId)
				.orElseThrow(() -> new IllegalArgumentException("No permission with id " + permissionId));
	}
}
