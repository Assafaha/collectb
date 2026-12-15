package com.example.collectb.collector.web;

import java.time.LocalDate;

/** {@code birthDate} may be left out once it is confirmed; {@code region} is the US state code. */
public record CollectorDetailsRequest(LocalDate birthDate, String country, String region) {
}
