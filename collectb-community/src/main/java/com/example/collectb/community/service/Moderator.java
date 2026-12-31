package com.example.collectb.community.service;

import java.util.UUID;

/**
 * Who decides. The caller has checked that they may: a brand's moderator for that brand only, the platform's for all.
 *
 * @param platform acts for the platform, not for a brand
 * @param steppedUp has just given a second factor, which anything about all rooms needs
 */
public record Moderator(UUID userId, boolean platform, boolean steppedUp) {
}
