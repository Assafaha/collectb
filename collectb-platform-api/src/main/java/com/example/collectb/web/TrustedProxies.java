package com.example.collectb.web;

import java.io.IOException;
import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import org.apache.catalina.connector.Request;
import org.apache.catalina.connector.Response;
import org.apache.catalina.util.NetMask;
import org.apache.catalina.valves.RemoteIpValve;
import org.apache.catalina.valves.ValveBase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.tomcat.ConfigurableTomcatWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import jakarta.servlet.ServletException;

/**
 * The visitor's address behind our own proxies (SEC-06): the sign-in limit, the second factor's limit and the audit log
 * all read it from the request. {@code collectb.web.trusted-proxies} names the proxies, as addresses or networks
 * ({@code 10.1.2.0/24}), separated by commas. Only from them is {@code X-Forwarded-For} believed, and of it only the
 * last address that is not itself one of them, because a visitor can put anything in front of that.
 *
 * <p>
 * Empty by default: nobody is believed. What is not clearly an address stops the application from starting, and so does
 * Spring's own forwarded-header support, which would believe every private address, or everybody.
 */
@Component
class TrustedProxies implements WebServerFactoryCustomizer<ConfigurableTomcatWebServerFactory> {

	private static final Logger log = LoggerFactory.getLogger(TrustedProxies.class);
	private static final Duration WARN_EVERY = Duration.ofMinutes(10);

	static final String PROPERTY = "collectb.web.trusted-proxies";
	/** Must say "none": left out, Spring Boot turns its own support on where it finds Kubernetes. */
	static final String STRATEGY = "server.request.header.forwarded.strategy";
	/** Any of these turns Spring Boot's own support on as well: the older name, and the settings of its own valve. */
	static final List<String> FORBIDDEN = List.of("server.forward-headers-strategy",
			"server.tomcat.remoteip.remote-ip-header", "server.tomcat.remoteip.protocol-header");
	/** Never a host name: that would be looked up, and whoever answers for the name would be trusted. */
	private static final Pattern NETWORK = Pattern.compile("(\\d{1,3}(\\.\\d{1,3}){3}|[0-9A-Fa-f:.]*:[0-9A-Fa-f:.]*)(/\\d{1,3})?");

	private final List<String> networks;

	TrustedProxies(@Value("${" + PROPERTY + ":}") String proxies, Environment environment) {
		if (!"none".equalsIgnoreCase(environment.getProperty(STRATEGY))) {
			throw new IllegalStateException(STRATEGY + " must be 'none': name the proxies in " + PROPERTY + " instead");
		}
		for (String forbidden : FORBIDDEN) {
			if (StringUtils.hasText(environment.getProperty(forbidden))) {
				throw new IllegalStateException(forbidden + " must not be set: name the proxies in " + PROPERTY + " instead");
			}
		}
		this.networks = proxies.isBlank() ? List.of()
				: Arrays.stream(proxies.split(",", -1)).map(String::trim).map(TrustedProxies::network).toList();
	}

	@Override
	public void customize(ConfigurableTomcatWebServerFactory factory) {
		if (networks.isEmpty()) {
			return;
		}
		RemoteIpValve valve = new RemoteIpValve();
		valve.setInternalProxies(String.join(",", networks));
		valve.setProtocolHeader(null); // only the address; scheme, host and port stay as they arrive
		factory.addEngineValves(valve, new OddAddressWarning());
	}

	/**
	 * Says so when a trusted proxy writes something else than a plain address, such as one with a port: the limits per
	 * address then do not work. The value stays as it is, because guessing at it would hide the mistake (SEC-09).
	 */
	private static class OddAddressWarning extends ValveBase {

		private final AtomicReference<Instant> last = new AtomicReference<>(Instant.MIN);

		OddAddressWarning() {
			super(true); // asynchronous requests pass through as well
		}

		@Override
		public void invoke(Request request, Response response) throws IOException, ServletException {
			if (!isPlain(request.getRemoteAddr())) {
				Instant now = Instant.now();
				Instant before = last.get();
				if (before.isBefore(now.minus(WARN_EVERY)) && last.compareAndSet(before, now)) {
					// without the value: it is a visitor's address, or whatever somebody sent
					log.warn("A proxy in {} sends X-Forwarded-For with something else than a plain address, such as one "
							+ "with a port. The limits per address do not work until it sends plain addresses.", PROPERTY);
				}
			}
			getNext().invoke(request, response);
		}

		private static boolean isPlain(String address) {
			try {
				// no address at all: the visitor is gone already, which says nothing about the proxy
				return address == null || !address.startsWith("[") && InetAddress.ofLiteral(address) != null;
			}
			catch (IllegalArgumentException ex) {
				return false;
			}
		}
	}

	private static String network(String proxy) {
		if (!NETWORK.matcher(proxy).matches()) {
			throw invalid(proxy, null);
		}
		String network = proxy.contains("/") ? proxy : proxy + (proxy.contains(":") ? "/128" : "/32");
		if (Integer.parseInt(network.substring(network.indexOf('/') + 1)) == 0) {
			throw invalid(proxy, null);
		}
		try {
			new NetMask(network);
		}
		catch (IllegalArgumentException ex) {
			throw invalid(proxy, ex);
		}
		return network;
	}

	private static IllegalStateException invalid(String proxy, Exception cause) {
		return new IllegalStateException(PROPERTY + " must hold addresses or networks separated by commas, not '" + proxy
				+ "'", cause);
	}
}
