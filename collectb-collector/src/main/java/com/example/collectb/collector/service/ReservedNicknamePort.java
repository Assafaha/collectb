package com.example.collectb.collector.service;

/**
 * Names no collector may take, such as a brand's. Implemented in collectb-platform-api, because brand names belong to
 * the Brand context.
 */
public interface ReservedNicknamePort {

	/** {@code nickname} already has a valid form. */
	boolean isReserved(String nickname);
}
