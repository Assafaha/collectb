package com.example.collectb.identity.security;

import java.io.IOException;

import org.springframework.security.web.DefaultRedirectStrategy;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Sends the post-login redirect as a path and query, dropping scheme and host.
 * <p>
 * The saved request carries the host this server saw. Behind a portal's dev server or a reverse
 * proxy that is not the host in the browser's address bar, and the session cookie does not follow
 * the browser there, so it would ask for the password again. The saved request is always one of
 * this server's own, so the relative form reaches it through whatever origin the browser used.
 */
public class SameOriginRedirectStrategy extends DefaultRedirectStrategy {

	@Override
	public void sendRedirect(HttpServletRequest request, HttpServletResponse response, String url) throws IOException {
		int scheme = url.indexOf("://");
		if (scheme < 0 || url.startsWith("/")) {
			super.sendRedirect(request, response, url);
			return;
		}
		int path = url.indexOf('/', scheme + 3);
		// Exactly one leading slash: "//host" would be read by the browser as another origin.
		String relative = path < 0 ? "/" : url.substring(path).replaceFirst("^[/\\\\]+", "/");
		response.sendRedirect(response.encodeRedirectURL(relative));
	}
}
