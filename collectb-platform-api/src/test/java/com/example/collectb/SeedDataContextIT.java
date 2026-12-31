package com.example.collectb;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * With only the baseline Liquibase context (what production uses) the schema and the reference roles and permissions
 * exist, but none of the development seed users, brand or role assignments.
 */
@SpringBootTest(properties = "spring.liquibase.contexts=baseline")
@Import(PostgresTestcontainerConfiguration.class)
class SeedDataContextIT {

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	void theBaselineContextAppliesReferenceDataButNoDevelopmentSeed() {
		assertThat(count("role")).as("roles are reference data").isPositive();
		assertThat(count("permission")).as("permissions are reference data").isPositive();
		assertThat(count("role_permission")).as("role permissions are reference data").isPositive();

		assertThat(count("platform_user")).as("no seed users").isZero();
		assertThat(count("identity_credential")).as("no seed credentials").isZero();
		assertThat(count("role_assignment")).as("no seed role assignments").isZero();
		assertThat(count("brand")).as("no seed brand").isZero();
		assertThat(count("collection")).as("no sample collection").isZero();
		assertThat(count("collectible_template")).as("no sample template").isZero();
		assertThat(count("media_asset")).as("no sample artwork").isZero();
		assertThat(count("adc")).as("no sample ADCs").isZero();
		assertThat(count("ownership_record")).as("no sample ownership").isZero();
		assertThat(jdbc.queryForObject("select count(*) from platform_user where email = 'padmin@example.com'",
				Integer.class)).isZero();
	}

	private int count(String table) {
		return jdbc.queryForObject("select count(*) from " + table, Integer.class);
	}
}
