package com.example.collectb.catalog.web;

import java.util.List;
import java.util.UUID;

public record RarityOrderRequest(List<UUID> rarityIds) {
}
