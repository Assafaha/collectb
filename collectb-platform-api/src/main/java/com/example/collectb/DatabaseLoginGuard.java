package com.example.collectb;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Refuses to start when the application's own database login owns the tables, their schema or the database, directly or
 * through another role, or is a superuser (PK-26): it could then switch off the triggers that keep the audit log, pack draws and passports written once.
 * Runs after Liquibase and before the web server takes a request.
 */
@Component
class DatabaseLoginGuard implements SmartInitializingSingleton {

	private final JdbcTemplate jdbc;

	DatabaseLoginGuard(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public void afterSingletonsInstantiated() {
		Boolean owner = jdbc.queryForObject("""
				SELECT (SELECT rolsuper FROM pg_roles WHERE rolname = current_user)
					OR EXISTS (SELECT 1 FROM pg_namespace WHERE nspname = 'public' AND pg_has_role(current_user, nspowner, 'MEMBER'))
					OR EXISTS (SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
					WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p') AND pg_has_role(current_user, c.relowner, 'MEMBER'))
				""", Boolean.class);
		if (!Boolean.FALSE.equals(owner)) {
			throw new IllegalStateException("spring.datasource.username must be a login (collectb_app) that is no superuser and does"
					+ " not own the tables, the schema or the database; the owner belongs in spring.liquibase.user only");
		}
	}
}
