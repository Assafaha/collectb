package com.example.collectb.audit.service;

import com.example.collectb.audit.model.AuditSource;

/** Where the current work came from. Implemented by the application, which knows the web request. */
public interface AuditSourceProvider {

	/** Never null: {@link AuditSource#NONE} without a request. */
	AuditSource current();
}
