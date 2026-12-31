package com.example.collectb.collector.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.collectb.collector.entity.Collector;
import com.example.collectb.collector.model.CollectorAccountStatus;
import com.example.collectb.collector.repository.CollectorRepository;

/**
 * The name other collectors see (CM-01). Unique whatever the capitals, changeable once every 30 days, and held for its
 * last owner for 90 days after they give it up, so nobody can pose as them.
 */
@Service
public class NicknameService {

	static final Duration CHANGE_EVERY = Duration.ofDays(30);
	static final Duration HOLD = Duration.ofDays(90);

	private static final Pattern FORM = Pattern.compile("[A-Za-z0-9_]{3,20}");
	private static final Logger log = LoggerFactory.getLogger(NicknameService.class);

	/** How a collector appears to others. A closed account has no nickname any more. */
	public record PublicName(String nickname, boolean closed) {
	}

	private final CollectorRepository collectors;
	private final ReservedNicknamePort reserved;

	public NicknameService(CollectorRepository collectors, ReservedNicknamePort reserved) {
		this.collectors = collectors;
		this.reserved = reserved;
	}

	/** Chooses or changes the collector's own nickname. Asking for the present one changes nothing. */
	@Transactional
	public Collector choose(UUID userId, String wanted) {
		String nickname = wanted == null ? "" : wanted.trim();
		if (!FORM.matcher(nickname).matches()) {
			throw new InvalidNicknameException();
		}
		Collector collector = collectors.findByUserIdForUpdate(userId)
				.orElseThrow(() -> new CollectorNotFoundException("Collector profile not found"));
		if (collector.getAccountStatus() != CollectorAccountStatus.ACTIVE) {
			throw NicknameRefusedException.inactive();
		}
		if (nickname.equals(collector.getNickname())) {
			return collector;
		}
		Instant now = Instant.now();
		Instant changeableFrom = changeableFrom(collector);
		if (changeableFrom != null && now.isBefore(changeableFrom)) {
			throw NicknameRefusedException.tooSoon(changeableFrom);
		}
		if (reserved.isReserved(nickname)) {
			throw NicknameRefusedException.unavailable();
		}
		collectors.releaseNickname(collector.getCollectorId(), now);
		if (collectors.claimNickname(nickname.toLowerCase(Locale.ROOT), collector.getCollectorId(), now,
				now.minus(HOLD)) == 0) {
			throw NicknameRefusedException.unavailable();
		}
		collector.changeNickname(nickname, now);
		log.info("Collector chose a nickname collectorId={}", collector.getCollectorId());
		return collector;
	}

	/** When the nickname may be changed next; null while there is none. */
	public static Instant changeableFrom(Collector collector) {
		return collector.getNicknameChangedAt() == null ? null : collector.getNicknameChangedAt().plus(CHANGE_EVERY);
	}

	/** The public names of many collectors in one read. Unknown ids are left out. */
	@Transactional(readOnly = true)
	public Map<UUID, PublicName> publicNames(Collection<UUID> collectorIds) {
		Map<UUID, PublicName> names = new HashMap<>();
		for (Collector collector : collectors.findAllById(collectorIds)) {
			boolean closed = collector.getAccountStatus() == CollectorAccountStatus.CLOSED;
			names.put(collector.getCollectorId(), new PublicName(closed ? null : collector.getNickname(), closed));
		}
		return names;
	}
}
