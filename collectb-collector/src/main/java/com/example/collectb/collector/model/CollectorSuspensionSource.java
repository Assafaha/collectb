package com.example.collectb.collector.model;

/** Who put a collector into SUSPENDED. An ADMIN hold is not lifted when the Identity user is reactivated. */
public enum CollectorSuspensionSource {
	IDENTITY, ADMIN
}
