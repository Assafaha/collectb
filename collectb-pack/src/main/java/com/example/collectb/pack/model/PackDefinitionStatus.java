package com.example.collectb.pack.model;

/** Pack definition lifecycle (decision PK-03), mirroring the template lifecycle. Transitions arrive with PK-11. */
public enum PackDefinitionStatus {
	DRAFT, READY_FOR_REVIEW, CHANGES_REQUESTED, APPROVED, PUBLISHED, RETIRED
}
