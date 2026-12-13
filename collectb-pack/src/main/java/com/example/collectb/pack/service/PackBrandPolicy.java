package com.example.collectb.pack.service;

import java.util.UUID;

/** Cross-context check implemented in the Platform API using the Brand module. */
public interface PackBrandPolicy {

	void requireActiveBrand(UUID brandId);

	/** The same rule, as a question. */
	boolean isBrandActive(UUID brandId);
}
