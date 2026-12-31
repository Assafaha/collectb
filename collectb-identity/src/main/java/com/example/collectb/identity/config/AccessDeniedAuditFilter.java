package com.example.collectb.identity.config;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

import com.example.collectb.audit.model.AuditAction;
import com.example.collectb.audit.model.AuditActor;
import com.example.collectb.audit.model.AuditEvent;
import com.example.collectb.audit.model.AuditOutcome;
import com.example.collectb.audit.service.AuditWriter;
import com.example.collectb.identity.security.AuditActors;

/**
 * Writes every refusal of a signed-in user to the audit log (E-04): URL rules, {@code @PreAuthorize} and refusals a
 * service throws itself, including those for another brand, and every other answer 403, such as a missing second
 * factor. It sits right after the filter that answers a refusal and passes the refusal on unchanged, so it can neither
 * allow nor alter one, also not when the log cannot be written.
 */
class AccessDeniedAuditFilter extends OncePerRequestFilter {

	private static final Logger log = LoggerFactory.getLogger(AccessDeniedAuditFilter.class);
	private static final int MAX_ID = 64;

	private final AuditWriter audit;

	AccessDeniedAuditFilter(AuditWriter audit) {
		this.audit = audit;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		try {
			chain.doFilter(request, response);
		}
		catch (ServletException | RuntimeException ex) {
			if (isDenial(ex)) {
				record(request);
			}
			throw ex;
		}
		if (response.getStatus() == HttpServletResponse.SC_FORBIDDEN) { // answered by an exception handler
			record(request);
		}
	}

	private static boolean isDenial(Throwable ex) {
		for (Throwable cause = ex; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
			if (cause instanceof AccessDeniedException) {
				return true;
			}
		}
		return false;
	}

	private void record(HttpServletRequest request) {
		record(audit, "ENDPOINT", endpoint(request), brand(request));
	}

	/** Only for a signed-in user, and never in the way of the refusal. */
	static void record(AuditWriter audit, String objectType, String objectId, UUID brandId) {
		try {
			AuditActor actor = AuditActors.current();
			if (actor.type() == AuditActor.Type.USER) {
				audit.recordAlone(AuditEvent.of(AuditAction.ACCESS_DENIED, AuditOutcome.DENIED, actor)
						.on(objectType, objectId).inBrand(brandId));
			}
		}
		catch (RuntimeException ex) {
			log.error("A refusal could not be written to the audit log", ex);
		}
	}

	/** Which method would have answered: our own name for it, so nothing the caller typed. Null before routing. */
	private static String endpoint(HttpServletRequest request) {
		if (!(request.getAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE) instanceof HandlerMethod method)) {
			return null;
		}
		String name = method.getBeanType().getSimpleName() + "." + method.getMethod().getName();
		return name.substring(0, Math.min(name.length(), MAX_ID));
	}

	/** The brand named in the address, when it is one: in the path or as a parameter. */
	private static UUID brand(HttpServletRequest request) {
		Object brand = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof Map<?, ?> path
				&& path.containsKey("brandId") ? path.get("brandId") : request.getParameter("brandId");
		try {
			return brand == null ? null : UUID.fromString(brand.toString());
		}
		catch (IllegalArgumentException ex) {
			return null;
		}
	}
}
