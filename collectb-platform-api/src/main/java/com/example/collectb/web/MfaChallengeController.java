package com.example.collectb.web;

import java.io.IOException;
import java.time.Instant;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.example.collectb.identity.security.PlatformUserPrincipal;
import com.example.collectb.identity.security.SameOriginRedirectStrategy;
import com.example.collectb.identity.service.MfaFactorService;
import com.example.collectb.identity.service.MfaFactorService.Verification;

/**
 * The second-factor page of the step-up (D-09, M-02). Reached only from the authorization endpoint when a client asks
 * for {@code acr_values=mfa}; it needs the password session. A correct code replaces the session's authentication
 * with the same user, marked with the time the factor was verified, on a new session id, and goes back to the saved
 * authorization request. A wrong code and a locked factor look the same.
 */
@Controller
public class MfaChallengeController {

	private final MfaFactorService mfa;
	private final HttpSessionSecurityContextRepository contexts = new HttpSessionSecurityContextRepository();
	private final SavedRequestAwareAuthenticationSuccessHandler afterStepUp = new SavedRequestAwareAuthenticationSuccessHandler();

	private final MfaAttemptThrottle throttle;

	public MfaChallengeController(MfaFactorService mfa, MfaAttemptThrottle throttle) {
		this.throttle = throttle;
		this.mfa = mfa;
		afterStepUp.setDefaultTargetUrl("/");
		afterStepUp.setRedirectStrategy(new SameOriginRedirectStrategy());
	}

	@GetMapping("/mfa")
	public String page(Authentication authentication, Model model) {
		model.addAttribute("enrolled", signedIn(authentication) != null && mfa.isEnrolled(signedIn(authentication).getUserId()));
		return "mfa";
	}

	@PostMapping("/mfa")
	public String verify(Authentication authentication, @RequestParam("code") String code, HttpServletRequest request,
			HttpServletResponse response, Model model) throws IOException, ServletException {
		PlatformUserPrincipal user = signedIn(authentication);
		if (user != null && !throttle.allow(user.getUserId(), request.getRemoteAddr())) {
			// the same answer as a wrong code; the code is not looked at
			response.setStatus(429);
			model.addAttribute("enrolled", true);
			model.addAttribute("error", true);
			return "mfa";
		}
		Verification result = user == null ? Verification.NOT_ENROLLED : mfa.verify(user.getUserId(), code);
		if (result != Verification.OK) {
			model.addAttribute("enrolled", result != Verification.NOT_ENROLLED);
			model.addAttribute("error", result == Verification.INVALID || result == Verification.LOCKED);
			return "mfa";
		}
		request.changeSessionId();
		Authentication stepped = UsernamePasswordAuthenticationToken.authenticated(
				user.withMfaVerifiedAt(Instant.now().getEpochSecond()), null, authentication.getAuthorities());
		SecurityContext context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(stepped);
		SecurityContextHolder.setContext(context);
		contexts.saveContext(context, request, response);
		afterStepUp.onAuthenticationSuccess(request, response, stepped);
		return null;
	}

	private static PlatformUserPrincipal signedIn(Authentication authentication) {
		return authentication != null && authentication.getPrincipal() instanceof PlatformUserPrincipal user ? user : null;
	}
}
