package com.example.collectb.audit.model;

import java.util.regex.Pattern;

/**
 * Where a request came from. Both values come from outside, so whatever does not fit is dropped or cut rather than
 * refused: a strange header must never stop the change that is being recorded.
 */
public record AuditSource(String ip, String userAgent) {

	/** Work without a request, for example a scheduled job. */
	public static final AuditSource NONE = new AuditSource(null, null);

	private static final int MAX_USER_AGENT = 200;
	private static final Pattern IP = Pattern.compile("[0-9A-Fa-f.:]{2,45}");

	public AuditSource {
		if (ip != null) {
			int zone = ip.indexOf('%');
			ip = zone < 0 ? ip : ip.substring(0, zone);
			ip = IP.matcher(ip).matches() ? ip : null;
		}
		if (userAgent != null) {
			userAgent = userAgent.substring(0, Math.min(userAgent.length(), MAX_USER_AGENT))
					.replaceAll("[^\\x20-\\x7E]", "?");
		}
	}
}
