package com.example.collectb.identity.security;

import java.net.InetAddress;
import java.net.Inet6Address;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Limits wrong passwords (SEC-03). After {@link #TRIES} in a row for one account no password is checked for a while: one
 * minute at first, twice as long each time, never more than {@link #MAX_PAUSE}. The pause always ends by itself, and
 * tries made during it do not make it longer. The account is what was typed, whether it exists or not, so the limit
 * says nothing about that.
 *
 * <p>An attempt counts before its password is checked, so that many at once cannot slip through; a right one takes it
 * back. Counts are per application instance and in memory, like those of the second factor.
 *
 * <p>A browser the account signed in with before is counted apart (SEC-05), so that others who guess cannot keep its owner
 * out. A right password clears only the count it was typed under: the owner signing in there gives a guesser no new tries.
 *
 * <p>There is a limit per address too, but not for private addresses: a proxy there stands for everybody behind it, and
 * one attacker would shut out all. A proxy with a public address must be named in {@code collectb.web.trusted-proxies}
 * (SEC-06), or the same happens.
 */
@Component
public class SignInLimit {

	static final int TRIES = 5;
	static final Duration FIRST_PAUSE = Duration.ofMinutes(1);
	static final Duration MAX_PAUSE = Duration.ofMinutes(15);
	/** An account nobody tried for this long starts afresh. */
	static final Duration FORGET = Duration.ofHours(24);
	static final int PER_ADDRESS = 300;
	static final Duration ADDRESS_WINDOW = Duration.ofMinutes(15);
	private static final int MAX_ENTRIES = 100_000;

	/** What to do with an attempt; {@code FIRST_REFUSED} is the first one refused in a pause. */
	public enum Decision {
		CHECK, FIRST_REFUSED, REFUSED
	}

	private static final class Account {
		private int failures;
		private int pauses;
		private Instant pausedUntil = Instant.MIN;
		private Instant last = Instant.MIN;
		private boolean refusalSeen;
		private boolean justRegistered;
	}

	private static final class Address {
		private Instant started;
		private int failures;
		private boolean refusalSeen;
	}

	private final Map<String, Account> accounts = bounded();
	private final Map<String, Address> addresses = bounded();
	private final Clock clock;

	@Autowired
	public SignInLimit() {
		this(Clock.systemUTC());
	}

	SignInLimit(Clock clock) {
		this.clock = clock;
	}

	/** Counts an attempt as a wrong password until {@link #succeeded} or {@link #takeBack} says otherwise. */
	public Decision attempt(String typedName, String address) {
		return attemptBy(key(typedName), publicNetwork(address), false); // hashing stays outside the lock
	}

	/**
	 * The same for a remembered browser, counted under {@link #apart}. Others at its address cannot shut it out: its own
	 * count limits it, and it can only guess at an account that signed in there.
	 */
	Decision attemptRemembered(String apart, String address) {
		return attemptBy(key(apart), publicNetwork(address), true);
	}

	private synchronized Decision attemptBy(String key, String network, boolean remembered) {
		Instant now = clock.instant();
		Address from = addressOf(network, now);
		Account known = accounts.get(key);
		if (known != null && known.justRegistered) {
			known.justRegistered = false; // once, whatever others at this address did
		}
		else if (!remembered && from != null && from.failures >= PER_ADDRESS) {
			return refused(from.refusalSeen, () -> from.refusalSeen = true);
		}
		Account account = accounts.computeIfAbsent(key, k -> new Account());
		if (now.isBefore(account.pausedUntil)) {
			return refused(account.refusalSeen, () -> account.refusalSeen = true);
		}
		if (account.last.isBefore(now.minus(FORGET))) {
			account.failures = 0;
			account.pauses = 0;
		}
		account.last = now;
		account.refusalSeen = false;
		if (++account.failures >= TRIES) {
			Duration pause = FIRST_PAUSE.multipliedBy(1L << Math.min(account.pauses, 10));
			account.pausedUntil = now.plus(pause.compareTo(MAX_PAUSE) > 0 ? MAX_PAUSE : pause);
			account.pauses++;
			account.failures = 0;
		}
		if (from != null) {
			from.failures++;
		}
		return Decision.CHECK;
	}

	/** The password was right: the account starts afresh. */
	public void succeeded(String typedName, String address) {
		String key = key(typedName);
		String network = publicNetwork(address);
		synchronized (this) {
			accounts.remove(key);
			giveBack(network);
		}
	}

	/**
	 * Somebody has just registered under this name. What was tried before is not about their account, and the sign-in
	 * that follows is checked in any case: the account exists by now.
	 */
	public void registered(String typedName) {
		String key = key(typedName);
		Account account = new Account();
		account.justRegistered = true;
		synchronized (this) {
			accounts.put(key, account);
		}
	}

	/** The password was not looked at, because something else failed. */
	public void takeBack(String typedName, String address) {
		takeBackBy(key(typedName), publicNetwork(address));
	}

	private synchronized void takeBackBy(String key, String network) {
		Account account = accounts.get(key);
		if (account != null && account.failures > 0) {
			account.failures--;
		}
		else if (account != null && account.pauses > 0) { // it was the last try, which started a pause
			account.pauses--;
			account.pausedUntil = Instant.MIN;
			account.failures = TRIES - 1;
		}
		if (account != null && account.failures == 0 && account.pauses == 0) {
			accounts.remove(key); // leaves nothing behind that could push out others
		}
		giveBack(network);
	}

	private void giveBack(String network) {
		Address from = addressOf(network, clock.instant());
		if (from != null && from.failures > 0) {
			from.failures--;
		}
	}

	private static Decision refused(boolean seen, Runnable markSeen) {
		markSeen.run();
		return seen ? Decision.REFUSED : Decision.FIRST_REFUSED;
	}

	private Address addressOf(String network, Instant now) {
		if (network == null) {
			return null;
		}
		Address from = addresses.computeIfAbsent(network, k -> new Address());
		if (from.started == null || !from.started.plus(ADDRESS_WINDOW).isAfter(now)) {
			from.started = now;
			from.failures = 0;
			from.refusalSeen = false;
		}
		return from;
	}

	/** What to count under where private addresses count too: one key for a public IPv6 /64, else the address itself. */
	public static String network(String address) {
		String network = publicNetwork(address);
		return network == null ? address : network;
	}

	/** The address, or its /64 for IPv6, which one household has to itself. Null when it is not a public one. */
	static String publicNetwork(String address) {
		if (address == null || !address.matches("[0-9.]+|[0-9a-fA-F:.]*:[0-9a-fA-F:.]*(%.*)?")) {
			return null; // never a host name: that would be looked up
		}
		try {
			InetAddress parsed = InetAddress.getByName(address);
			byte[] bytes = parsed.getAddress();
			boolean uniqueLocal = parsed instanceof Inet6Address && (bytes[0] & 0xfe) == 0xfc;
			boolean shared = bytes.length == 4 && (bytes[0] & 0xff) == 100 && (bytes[1] & 0xc0) == 64; // 100.64.0.0/10
			if (shared || parsed.isLoopbackAddress() || parsed.isSiteLocalAddress() || parsed.isLinkLocalAddress()
					|| parsed.isAnyLocalAddress() || uniqueLocal) {
				return null;
			}
			return HexFormat.of().formatHex(bytes, 0, bytes.length == 16 ? 8 : 4);
		}
		catch (UnknownHostException ex) {
			return null;
		}
	}

	/**
	 * The one spelling of a typed name. The account must be looked up by it too: the database folds some letters
	 * differently (U+0130 becomes a plain i), and each such spelling would get tries of its own.
	 */
	static String name(String typed) {
		return typed == null ? "" : typed.trim().toLowerCase(Locale.ROOT);
	}

	/** What to count under for a browser the account signed in with before. No name can be this: it has a line break. */
	static String apart(String typedName, UUID browser) {
		return name(typedName) + "\n" + browser;
	}

	/** A hash, because people type passwords into the wrong field, and because it has a fixed length. */
	private static String key(String typedName) {
		String name = name(typedName);
		try {
			return HexFormat.of().formatHex(
					MessageDigest.getInstance("SHA-256").digest(name.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** Forgets what was used longest ago when it is full, so that made-up names cannot fill the memory. */
	static <V> Map<String, V> bounded() {
		return new LinkedHashMap<>(16, 0.75f, true) {
			@Override
			protected boolean removeEldestEntry(Map.Entry<String, V> eldest) {
				return size() > MAX_ENTRIES;
			}
		};
	}
}
