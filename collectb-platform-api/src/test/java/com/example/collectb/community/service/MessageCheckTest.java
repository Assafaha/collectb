package com.example.collectb.community.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.example.collectb.community.service.ChatRefusedException.Reason;

class MessageCheckTest {

	private final MessageCheck check = new MessageCheck(new String[] { "darn", " Heck " });

	private void refused(Reason reason, String... texts) {
		for (String text : texts) {
			assertThatThrownBy(() -> check.accept(text)).as(text).isInstanceOfSatisfying(ChatRefusedException.class,
					ex -> assertThat(ex.getReason()).isEqualTo(reason));
		}
	}

	@Test
	void ordinaryMessagesPass() {
		for (String text : new String[] { "Got #0042 today!", "Mine is 25/100, yours?", "See you on 2026-12-27 18:30",
				"Wait... what? No way.", "It costs 1,250.00", "Pok\u00e9mon \u05e9\u05dc\u05d5\u05dd",
				"family \ud83d\udc68\u200d\ud83d\udc69\u200d\ud83d\udc67", "darning socks", "3.5 stars", "e.g. this one" }) {
			assertThat(check.accept(text)).isEqualTo(text);
		}
	}

	@Test
	void theTextIsTidied() {
		assertThat(check.accept("  a\r\n\r\n\r\n\r\nb\u200b ")).isEqualTo("a\n\nb");
	}

	@Test
	void waysToMakeContactAreRefused() {
		refused(Reason.CONTACT_DETAILS, "https://x.example", "HTTP://X", "www.site.example", "go to cards.com now",
				"discord.gg/abc", "me@mail.example", "call 0501234567", "+1 (212) 555-0100", "050-123 45 67",
				"\uff17\uff17\uff17\uff11\uff12\uff13\uff14\uff15\uff16\uff17", "car\u200dds.com");
	}

	@Test
	void blockedWordsAreRefusedAsWholeWords() {
		refused(Reason.BLOCKED_WORD, "well darn", "DARN!", "oh,heck", "d\u200darn", "\uff44\uff41\uff52\uff4e");
	}

	@Test
	void emptyLongAndHarmfulTextsAreRefused() {
		refused(Reason.EMPTY, null, "", " \n ", "\u200b");
		refused(Reason.TOO_LONG, "a".repeat(501));
		refused(Reason.BAD_CHARACTERS, "a\u0000b", "a\u202eb", "a\ud83db");
		assertThat(check.accept("\ud83d\ude00".repeat(500))).hasSize(1000);
	}
}
