package com.example.collectb.identity.security;

import org.springframework.security.authentication.BadCredentialsException;

/** The password was not checked, because there were too many wrong ones. The caller is told what a wrong one is told. */
public class SignInLimitedException extends BadCredentialsException {

	public SignInLimitedException() {
		super("Bad credentials");
	}
}
