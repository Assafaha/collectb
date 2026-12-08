package com.example.collectb.brand.service;

import java.util.UUID;

/** The public facts of a brand whose license is active. */
public record ActiveBrand(UUID brandId, String brandCode, String name, String description) {
}
