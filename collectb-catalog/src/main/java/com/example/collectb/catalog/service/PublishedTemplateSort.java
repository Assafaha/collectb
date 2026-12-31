package com.example.collectb.catalog.service;

/** The orders a visitor may read a collection's templates in. */
public enum PublishedTemplateSort {
	/** By template code: the order of the set. */
	SET, NAME,
	/** Highest rarity level first. */
	RARITY,
	/** Smallest edition first. */
	EDITION
}
