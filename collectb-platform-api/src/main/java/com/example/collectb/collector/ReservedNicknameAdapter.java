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

	private final BrandNameDirectory brands;
	private final MessageCheck words;

	public ReservedNicknameAdapter(BrandNameDirectory brands, MessageCheck words) {
		this.brands = brands;
		this.words = words;
	}

	@Override
	public boolean isReserved(String nickname) {
		String plain = plain(nickname);
		String letters = plain.replaceAll("[0-9]", "");
		return INSIDE.stream().anyMatch(plain::contains) || WHOLE.contains(letters)
				|| words.hasBlockedWord(nickname.replaceAll("[0-9_]+", " "))
				|| brands.names().stream().map(ReservedNicknameAdapter::plain)
						.anyMatch(brand -> !brand.isEmpty() && (brand.equals(plain) || brand.equals(letters)));
	}

	/** Lower case, without accents and without anything but letters and digits: "Pokémon" and "Poke_mon" are the same. */
	private static String plain(String name) {
		return Normalizer.normalize(name, Normalizer.Form.NFD).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
	}
}
