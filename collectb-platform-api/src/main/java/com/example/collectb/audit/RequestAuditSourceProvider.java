package com.example.collectb.audit;

import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.example.collectb.audit.model.AuditSource;
import com.example.collectb.audit.service.AuditSourceProvider;

/**
 * Takes the address and the user agent from the current web request. The address is the one that connected: behind a
 * proxy that is the proxy, until the deployment tells Spring which forwarded headers to trust.
 */
@Component
class RequestAuditSourceProvider implements AuditSourceProvider {

	@Override
	public AuditSource current() {
		return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes request
				? new AuditSource(request.getRequest().getRemoteAddr(), request.getRequest().getHeader("User-Agent"))
				: AuditSource.NONE;
	}
}
