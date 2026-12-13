package com.example.collectb.adc.service;

import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Keys that seal pack draw records (PK-23). They are secrets and must not live in the database the seals protect.
 *
 * @param activeKeyId the key new packs are sealed with
 * @param keys base64 keys of at least 32 bytes by id; a retired key stays while an unopened pack uses it
 * @param devKeyFile development only: a key is generated into this file and used under the id {@code dev}
 */
@ConfigurationProperties("collectb.adc.pack-seal")
public record PackSealProperties(String activeKeyId, Map<String, String> keys, String devKeyFile) {

	/** Redacted: holds secrets. */
	@Override
	public String toString() {
		return "PackSealProperties[activeKeyId=" + activeKeyId + "]";
	}
}
