package com.example.collectb.catalog.service;

/** The template, or the collection it belongs to, is not PUBLISHED, so nothing can be issued from it. */
public class TemplateNotPublishedException extends RuntimeException {

	public TemplateNotPublishedException(String message) {
		super(message);
	}
}
