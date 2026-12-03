package com.example.collectb.catalog.web;

import java.time.Instant;
import java.util.Map;

import com.example.collectb.catalog.service.MediaUploadTicket;

public record MediaUploadTicketResponse(String objectKey, String storageUri, String deliveryUri, String uploadUrl,
		String method, Map<String, String> requiredHeaders, Instant expiresAt) {

	public static MediaUploadTicketResponse from(MediaUploadTicket ticket) {
		return new MediaUploadTicketResponse(ticket.objectKey(), ticket.storageUri().toString(),
				ticket.deliveryUri() == null ? null : ticket.deliveryUri().toString(), ticket.uploadUrl().toString(),
				ticket.method(), ticket.requiredHeaders(), ticket.expiresAt());
	}
}
