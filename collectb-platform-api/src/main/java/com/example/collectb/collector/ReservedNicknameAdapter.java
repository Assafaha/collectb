package com.example.collectb.collector;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.example.collectb.brand.service.BrandNameDirectory;
import com.example.collectb.collector.service.ReservedNicknamePort;
import com.example.collectb.community.service.MessageCheck;

/** Keeps collectors from posing as a brand or as the platform, and blocked words out of nicknames. */
@Component
public class ReservedNicknameAdapter implements ReservedNicknamePort {

	/** Refused anywhere in a nickname. */
	private static final List<String> INSIDE = List.of("collectb", "official", "moderator");
	/** Refused as the whole nickname, not counting digits and underscores. */
	private static final Set<String> WHOLE = Set.of("admin", "administrator", "support", "staff", "team", "mod",
			"system", "helpdesk", "formercollector");

	/** A nickname with this many digits may be a phone number. */
	private static final int PHONE_DIGITS = 7;

	private final BrandNameDirectory brands;
	private final MessageCheck words;

	public ReservedNicknameAdapter(BrandNameDirectory brands, MessageCheck words) {
		this.brands = brands;
		this.words = words;
	}

	@Override
	public boolean isReserved(String nickname) {
		String plain = plain(nickname);
		if (plain.replaceAll("[^0-9]", "").length() >= PHONE_DIGITS
				|| words.hasBlockedWord(nickname.replaceAll("[0-9_]+", " "))) {
			return true;
		}
		// as written, without digits, and with digits read as the letters they look like
		Set<String> readings = Set.copyOf(List.of(plain, plain.replaceAll("[0-9]", ""),
				asLetters(plain.replaceAll("[0-9]+$", ""))));
		return readings.stream().anyMatch(name -> INSIDE.stream().anyMatch(name::contains) || WHOLE.contains(name))
				|| brands.names().stream().map(ReservedNicknameAdapter::plain).filter(brand -> !brand.isEmpty())
						.anyMatch(brand -> readings.stream().anyMatch(name -> speaksFor(brand, name)));
	}

	/** "Pokemon", "Pokemon_Support" and "team_pokemon", but not a fan's "pokemon_fan". */
	private static boolean speaksFor(String brand, String name) {
		return name.equals(brand)
				|| WHOLE.stream().anyMatch(role -> name.equals(brand + role) || name.equals(role + brand));
	}

	private static String asLetters(String name) {
		return name.replace('0', 'o').replace('1', 'i').replace('3', 'e').replace('4', 'a').replace('5', 's');
	}

	/** Lower case, without accents and without anything but letters and digits: "Pokémon" and "Poke_mon" are the same. */
	private static String plain(String name) {
		return Normalizer.normalize(name, Normalizer.Form.NFD).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
	}
}
