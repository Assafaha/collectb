package com.example.collectb.commerce.model;

/**
 * One reconciliation run. {@code orphans} are payments at the provider that no sale of ours explains,
 * {@code mismatches} disagree with their sale even after applying them, and {@code stuck} are sales whose money or pack
 * has been in the wrong place for long. Any of the three needs a person.
 */
public record ReconciliationReport(int compared, int applied, int orphans, int mismatches, long stuck, boolean failed) {

	public boolean needsAttention() {
		return failed || orphans > 0 || mismatches > 0 || stuck > 0;
	}
}
