package com.example.collectb.catalog.web;

import java.time.Instant;

import com.example.collectb.catalog.service.MediaDownloadUrl;

public record MediaContentUrlResponse(String url, Instant expiresAt) {

	public static MediaContentUrlResponse from(MediaDownloadUrl download) {
		return new MediaContentUrlResponse(download.url().toString(), download.expiresAt());
	}
}
