package com.example.collectb.collector.service;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Set;

/** The checks on what a collector says about themselves: birth date, country and, for the US, state. */
final class ProfileDetails {

	private static final Set<String> COUNTRIES = Set.of(Locale.getISOCountries());

	/** The 50 states, DC and the territories whose residents are US residents. */
	static final Set<String> US_REGIONS = Set.of("AL", "AK", "AZ", "AR", "CA", "CO", "CT", "DE", "FL", "GA", "HI", "ID",
			"IL", "IN", "IA", "KS", "KY", "LA", "ME", "MD", "MA", "MI", "MN", "MS", "MO", "MT", "NE", "NV", "NH", "NJ",
			"NM", "NY", "NC", "ND", "OH", "OK", "OR", "PA", "RI", "SC", "SD", "TN", "TX", "UT", "VT", "VA", "WA", "WV",
			"WI", "WY", "DC", "PR", "GU", "VI", "AS", "MP");

	private ProfileDetails() {
	}

	static LocalDate birthDate(LocalDate value, LocalDate today) {
		if (value.isAfter(today)) {
			throw new InvalidProfileDetailsException("The birth date cannot be in the future");
		}
		if (value.isBefore(today.minusYears(120))) {
			throw new InvalidProfileDetailsException("The birth date is not plausible");
		}
		return value;
	}

	static String country(String value) {
		String code = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
		if (!COUNTRIES.contains(code)) {
			throw new InvalidProfileDetailsException("The country must be a two-letter ISO country code");
		}
		return code;
	}

	/** US: required, a state, DC or territory code. Anywhere else: none is kept. */
	static String region(String country, String value) {
		String code = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
		if (!"US".equals(country)) {
			return null;
		}
		if (!US_REGIONS.contains(code)) {
			throw new InvalidProfileDetailsException("A US state is required, as its two-letter code");
		}
		return code;
	}
}
