package com.example.collectb.identity.config;

import java.io.IOException;
import java.util.Arrays;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.savedrequest.RequestCache;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import com.example.collectb.audit.service.AuditWriter;
import com.example.collectb.identity.security.PlatformUserDetailsService;
import com.example.collectb.identity.security.PlatformUserPrincipal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Stops an authorization request for the brand portal from a signed-in account that may not use it (SEC-01): the
 * request is saved and the person is sent to the sign-in page, where another account can sign in and continue. Roles
 * are read as they are now. {@code /oauth2/token} applies the same rule, so this is only the visible half.
 */
class BrandPortalAccessFilter extends OncePerRequestFilter {

	// matched on the decoded path, as the authorization endpoint itself matches, so an encoded path cannot skip it
	private static final RequestMatcher AUTHORIZE = PathPatternRequestMatcher.withDefaults().matcher("/oauth2/authorize");

	private final PlatformUserDetailsService users;
	private final RequestCache requestCache;
	private final AuditWriter audit;

	BrandPortalAccessFilter(PlatformUserDetailsService users, RequestCache requestCache, AuditWriter audit) {
		this.audit = audit;
		this.users = users;
		this.requestCache = requestCache;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (!AUTHORIZE.matches(request)
				|| !BrandPortalAccess.CLIENT_ID.equals(request.getParameter("client_id"))
				|| authentication == null || authentication instanceof AnonymousAuthenticationToken
				|| !(authentication.getPrincipal() instanceof PlatformUserPrincipal signedIn)
				|| users.findCurrent(signedIn.getUserId()).filter(BrandPortalAccess::allows).isPresent()) {
			chain.doFilter(request, response);
			return;
		}
		AccessDeniedAuditFilter.record(audit, "CLIENT", BrandPortalAccess.CLIENT_ID, null);
		String prompt = request.getParameter("prompt");
		if (prompt != null && Arrays.asList(prompt.split("\\s+")).contains("none")) {
			response.sendError(HttpServletResponse.SC_BAD_REQUEST, "This account may not use the brand portal");
			return;
		}
		requestCache.saveRequest(request, response);
		response.sendRedirect(request.getContextPath() + "/login?notAllowed");
	}
}
