package com.example.collectb;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** PK-26: the application's database login reads and writes rows, and can do nothing to the tables themselves. */
@SpringBootTest
@Import(PostgresTestcontainerConfiguration.class)
class DatabaseLoginIT {

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	void theApplicationCannotTouchTheTablesOrTheirGuards() {
		assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("collectb_app");
		for (String statement : List.of("ALTER TABLE audit_event DISABLE TRIGGER USER",
				"DROP TRIGGER trg_pack_draw_immutable ON pack_draw", "TRUNCATE audit_event", "DROP TABLE audit_event",
				"CREATE TABLE public.mine (id INTEGER)", "SET session_replication_role = replica", "SET ROLE test",
				"CREATE ROLE other", "CREATE OR REPLACE FUNCTION public.refuse_audit_event_change() RETURNS trigger "
						+ "LANGUAGE plpgsql AS $$ BEGIN RETURN NEW; END $$",
				"SELECT * FROM databasechangelog", "DELETE FROM databasechangelog")) {
			assertThatThrownBy(() -> jdbc.execute(statement)).as(statement)
					.rootCause().message().containsAnyOf("permission denied", "must be owner");
		}
	}

	@Test
	void theApplicationReadsAndWritesEveryOtherTable() {
		List<String> missing = jdbc.queryForList("""
				SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
				WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p') AND c.relname NOT LIKE 'databasechangelog%'
					AND NOT (has_table_privilege(c.oid, 'SELECT') AND has_table_privilege(c.oid, 'INSERT')
						AND has_table_privilege(c.oid, 'UPDATE') AND has_table_privilege(c.oid, 'DELETE'))
				""", String.class);
		assertThat(missing).isEmpty();
	}

	@Test
	void theApplicationDoesNotStartAsTheOwner() {
		assertThatCode(() -> new DatabaseLoginGuard(jdbc).afterSingletonsInstantiated()).doesNotThrowAnyException();
		assertThatThrownBy(() -> new DatabaseLoginGuard(OwnerJdbc.of(jdbc)).afterSingletonsInstantiated())
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("spring.datasource.username");

		// an owner of the schema alone could drop a table and make it again without its guards
		JdbcTemplate owner = OwnerJdbc.of(jdbc);
		owner.execute("ALTER SCHEMA public OWNER TO collectb_app");
		try {
			assertThatThrownBy(() -> new DatabaseLoginGuard(jdbc).afterSingletonsInstantiated())
					.isInstanceOf(IllegalStateException.class);
		}
		finally {
			owner.execute("ALTER SCHEMA public OWNER TO pg_database_owner");
		}
	}
}
