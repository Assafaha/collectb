package com.example.collectb.commerce.model;

/**
 * What a provider event did. {@code IGNORED_STALE} repeats or predates what is already known; {@code CONFLICT}
 * contradicts it and needs reconciliation. {@code DUPLICATE} is only returned, never stored.
 */
public enum EventOutcome {
	APPLIED, IGNORED_STALE, CONFLICT, DUPLICATE
}
