package com.example.collectb.catalog.web;

/** Asks for permission to upload one file: its name, content type, exact size and SHA-256 (hex). */
public record CreateMediaUploadRequest(String fileName, String contentType, Long sizeBytes, String checksum) {
}
