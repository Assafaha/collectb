package com.example.collectb.identity.security;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.AccountStatusException;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.event.AuthenticationFailureBadCredentialsEvent;
import org.springframework.security.core.Authentication;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.example.collectb.identity.security.SignInLimit.Decision;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Puts {@link SignInLimit} around the one password check, which the login page and the login API share. Of the attempts
 * refused in one pause only the first goes to the audit log, so that guessing cannot fill it; Spring Security publishes
 * no event for {@link SignInLimitedException} itself. A browser the account signed in with before has a count of its own.
 */
public class LimitedAuthenticationProvider implements AuthenticationProvider {

	private static final Logger log = LoggerFactory.getLogger(LimitedAuthenticationProvider.class);

	/** The size of platform_user.email. */
	private static final int MAX_NAME = 320;

	private final AuthenticationProvider passwords;
	private final SignInLimit limit;
	private final RememberedBrowsers browsers;
	private final ApplicationEventPublisher events;

	public LimitedAuthenticationProvider(AuthenticationProvider passwords, SignInLimit limit,
			RememberedBrowsers browsers, ApplicationEventPublisher events) {
		this.passwords = passwords;
		this.limit = limit;
		this.browsers = browsers;
		this.events = events;
	}

	@Override
	public Authentication authenticate(Authentication authentication) {
		String name = authentication.getName();
		if (!possible(SignInLimit.name(name), authentication.getCredentials())) {
			throw new SignInLimitedException();
		}
		HttpServletRequest request = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes current
				? current.getRequest() : null;
		String address = request == null ? null : request.getRemoteAddr();
		UUID browser = browsers.find(request, name);
		String counted = browser == null ? name : SignInLimit.apart(name, browser);
		Decision decision = browser == null ? limit.attempt(counted, address)
				: limit.attemptRemembered(counted, address);
		if (decision != Decision.CHECK) {
			SignInLimitedException refused = new SignInLimitedException();
			if (decision == Decision.FIRST_REFUSED) {
				log.warn("Sign-in paused after too many wrong passwords");
				events.publishEvent(new AuthenticationFailureBadCredentialsEvent(authentication, refused));
			}
			throw refused;
		}
		Authentication result;
		try {
			result = passwords.authenticate(authentication);
		}
		catch (BadCredentialsException | AccountStatusException ex) {
			throw ex;
		}
		catch (RuntimeException ex) {
			limit.takeBack(counted, address);
			throw ex;
		}
		limit.succeeded(counted, address);
		return result;
	}

	/** What no account can have is not looked at: it costs no password check, so it must not cost memory either. */
	private static boolean possible(String name, Object password) {
		return !name.isEmpty() && name.length() <= MAX_NAME
				&& name.chars().noneMatch(Character::isISOControl) && password != null && !password.toString().isEmpty();
	}

	@Override
	public boolean supports(Class<?> authentication) {
		return passwords.supports(authentication);
	}
}
