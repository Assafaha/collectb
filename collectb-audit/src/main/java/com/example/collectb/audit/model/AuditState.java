package com.example.collectb.audit.model;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** The state before or after a change, as ids and states only: {@code AuditState.of("status", "ACTIVE")}. */
public record AuditState(SortedMap<String, List<String>> values) {

	private static final int MAX_VALUES = 300;
	private static final int MAX_NAMES = 20;
	private static final Pattern NAME = Pattern.compile("[a-z][A-Za-z0-9]{0,39}");

	public AuditState {
		TreeMap<String, List<String>> copy = new TreeMap<>();
		int count = 0;
		for (var entry : values.entrySet()) {
			if (!NAME.matcher(entry.getKey()).matches()) {
				throw new IllegalArgumentException("Not a field name for an audit state");
			}
			List<String> list = List.copyOf(entry.getValue());
			list.forEach(value -> AuditValues.requireSafe(value, "value of " + entry.getKey()));
			count += list.size();
			copy.put(entry.getKey(), list);
		}
		if (copy.isEmpty() || copy.size() > MAX_NAMES || count > MAX_VALUES) {
			throw new IllegalArgumentException("An audit state has 1 to " + MAX_NAMES + " fields and at most "
					+ MAX_VALUES + " values");
		}
		values = Collections.unmodifiableSortedMap(copy);
	}

	public static AuditState of(String name, String value) {
		return of(name, List.of(value));
	}

	/** For a set, such as the permissions of a role. The values are sorted, so two states compare. */
	public static AuditState of(String name, Collection<String> values) {
		return new AuditState(new TreeMap<>(Map.of(name, values.stream().sorted().toList())));
	}

	public AuditState and(String name, String value) {
		return and(name, List.of(value));
	}

	public AuditState and(String name, Collection<String> more) {
		TreeMap<String, List<String>> all = new TreeMap<>(values);
		all.put(name, more.stream().sorted().toList());
		return new AuditState(all);
	}
}
