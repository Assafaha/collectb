package com.example.collectb.community.service;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.example.collectb.community.service.ChatRefusedException.Reason;

/**
 * What may be written (CM-03). Rooms mix adults and teenagers, so links, e-mail addresses and phone numbers are refused.
 * A determined person gets around this; it stops the easy cases, and reporting (CM-05) covers the rest.
 */
@Component
public class MessageCheck {

	static final int MAX_LENGTH = 500;

	/** Control characters other than a new line, and the marks that reverse the direction of text. */
	private static final Pattern BAD = Pattern.compile("[\\p{Cc}&&[^\n]]|[\\u202A-\\u202E\\u2066-\\u2069]");
	private static final Pattern INVISIBLE = Pattern.compile("[\\u200B\\u2060\\uFEFF]");
	private static final Pattern LINK = Pattern.compile("https?:|www\\.|[a-z0-9-]\\.(?:com|net|org|io|gg|me|co|tv|app|dev|info|"
			+ "biz|xyz|online|shop|site|store|link|ly|uk|de|fr|il|ru|cn)(?![a-z0-9-])");
	private static final Pattern EMAIL = Pattern.compile("[a-z0-9._%+-]+@[a-z0-9-]+\\.[a-z]{2,}");
	private static final Pattern DATE = Pattern.compile("\\b\\d{4}-\\d{2}-\\d{2}\\b");
	/** Nine digits or more, with at most two separators between them. */
	private static final Pattern PHONE = Pattern.compile("\\d(?:[\\s().+/-]{0,2}\\d){8,}");

	private final Set<String> blockedWords;

	public MessageCheck(@Value("${collectb.community.blocked-words:}") String[] blockedWords) {
		this.blockedWords = Arrays.stream(blockedWords).map(word -> word.trim().toLowerCase(Locale.ROOT))
				.filter(word -> !word.isEmpty()).collect(Collectors.toUnmodifiableSet());
	}

	/** The text as it is stored, without judging it. */
	String stored(String raw) {
		return INVISIBLE.matcher(raw == null ? "" : raw.replace("\r\n", "\n")).replaceAll("").strip()
				.replaceAll("\n{3,}", "\n\n");
	}

	/** The text as it will be stored, or a refusal. */
	String accept(String raw) {
		String text = stored(raw);
		if (text.isEmpty()) {
			throw new ChatRefusedException(Reason.EMPTY);
		}
		if (text.codePointCount(0, text.length()) > MAX_LENGTH) {
			throw new ChatRefusedException(Reason.TOO_LONG);
		}
		if (BAD.matcher(text).find() || text.codePoints().anyMatch(c -> Character.getType(c) == Character.SURROGATE)) {
			throw new ChatRefusedException(Reason.BAD_CHARACTERS);
		}
		String plain = plain(text);
		if (LINK.matcher(plain).find() || EMAIL.matcher(plain).find()
				|| PHONE.matcher(DATE.matcher(plain).replaceAll("x")).find()) {
			throw new ChatRefusedException(Reason.CONTACT_DETAILS);
		}
		if (hasBlockedWord(text)) {
			throw new ChatRefusedException(Reason.BLOCKED_WORD);
		}
		return text;
	}

	/** Whole words only, so that harmless words which contain one are left alone. */
	public boolean hasBlockedWord(String text) {
		return Arrays.stream(plain(text).split("[^\\p{L}\\p{N}]+")).anyMatch(blockedWords::contains);
	}

	/** Full-width and other look-alike forms become plain ones, and joiners inside words disappear. */
	private static String plain(String text) {
		return Normalizer.normalize(text, Normalizer.Form.NFKC).replaceAll("\\p{Cf}", "").toLowerCase(Locale.ROOT);
	}
}
