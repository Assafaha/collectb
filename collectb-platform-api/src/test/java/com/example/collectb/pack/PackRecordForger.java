package com.example.collectb.pack;

import org.springframework.jdbc.core.JdbcTemplate;

import com.example.collectb.OwnerJdbc;

/**
 * Changes write-once pack records as someone who owns the tables could, by switching the guards off around the
 * statements. One block, so it is atomic. Test code only: the application has no such switch.
 */
public final class PackRecordForger {

	private static final String[] TABLES = { "pack_draw", "pack_draw_input", "pack_slot_item", "pack_adc",
			"pack_transfer", "pack_void", "pack_refund", "pack_mint_operator_action", "system_refund",
			"brand_payout_accrual", "brand_payout_batch", "brand_payout_batch_item",
			"card_transfer", "seller_payout", "seller_payout_item", "registry_entry" };

	private PackRecordForger() {
	}

	public static void run(JdbcTemplate jdbc, String... statements) {
		StringBuilder sql = new StringBuilder("DO $forge$ BEGIN ");
		for (String table : TABLES) {
			sql.append("ALTER TABLE ").append(table).append(" DISABLE TRIGGER USER; ");
		}
		for (String statement : statements) {
			sql.append(statement).append("; ");
		}
		for (String table : TABLES) {
			sql.append("ALTER TABLE ").append(table).append(" ENABLE TRIGGER USER; ");
		}
		OwnerJdbc.of(jdbc).execute(sql.append("END $forge$").toString());
	}
}
