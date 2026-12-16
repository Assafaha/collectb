package com.example.collectb.vault;

import java.util.UUID;

/** Event {@code pack.opened} v1: the pack was opened, so its cards may be revealed. Names no ADC (PK-04). */
public record PackOpened(UUID packId) {
}
