package com.example.collectb.identity.config;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.savedrequest.RequestCache;
import org.springframework.web.filter.OncePerRequestFilter;

import com.example.collectb.identity.security.PlatformUserPrincipal;

/**
 * Step-up (D-09, M-02): an authorization request with {@code acr_values=mfa} is sent to the second-factor page unless
 * the signed-in session verified a factor within the window. The request is saved first, so the authorization
 * continues where it left off once the page succeeds. A silent request ({@code prompt=none}) cannot show a page and is
 * answered with a plain 400, never a redirect to the client.
 */
class StepUpAuthorizationFilter extends OncePerRequestFilter {

	private final RequestCache requestCache;
	private final Duration window;

	StepUpAuthorizationFilter(RequestCache requestCache, Duration window) {
		this.requestCache = requestCache;
		this.window = window;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		if (!request.getRequestURI().equals(request.getContextPath() + "/oauth2/authorize") || !asksForMfa(request)) {
			chain.doFilter(request, response);
			return;
		}
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication == null || authentication instanceof AnonymousAuthenticationToken
				|| !authentication.isAuthenticated() || !(authentication.getPrincipal() instanceof PlatformUserPrincipal user)
				|| user.hasFreshSecondFactor(Instant.now(), window)) {
			chain.doFilter(request, response);
			return;
		}
		String prompt = request.getParameter("prompt");
		if (prompt != null && Arrays.asList(prompt.split("\\s+")).contains("none")) {
			response.sendError(HttpServletResponse.SC_BAD_REQUEST, "A second factor needs an interactive sign-in");
			return;
		}
		requestCache.saveRequest(request, response);
		response.sendRedirect(request.getContextPath() + "/mfa");
	}

	private static boolean asksForMfa(HttpServletRequest request) {
		String acr = request.getParameter("acr_values");
		return acr != null && Arrays.asList(acr.trim().split("\\s+")).contains("mfa");
	}
}
