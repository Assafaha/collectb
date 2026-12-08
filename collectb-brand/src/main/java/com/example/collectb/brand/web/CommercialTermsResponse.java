package com.example.collectb.brand.web;

import java.util.List;

import com.example.collectb.brand.service.CommercialTerms;

/** The terms in force now (platform defaults when there is no contract version) and every version, newest first. */
public record CommercialTermsResponse(CommercialTerms current, List<CommercialTerms> versions) {
}
