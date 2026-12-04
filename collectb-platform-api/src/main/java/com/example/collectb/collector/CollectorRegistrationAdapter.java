package com.example.collectb.collector;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.collectb.collector.service.CollectorService;
import com.example.collectb.identity.service.CollectorRegistrationPort;

/** Connects Identity's registration flow to the Collector context without either depending on the other. */
@Component
public class CollectorRegistrationAdapter implements CollectorRegistrationPort {

	private final CollectorService collectorService;

	public CollectorRegistrationAdapter(CollectorService collectorService) {
		this.collectorService = collectorService;
	}

	@Override
	public void onCollectorRegistered(UUID userId, String displayName) {
		collectorService.createForUser(userId, displayName);
	}

	@Override
	public void onCollectorRoleGranted(UUID userId, String displayName) {
		collectorService.createForUser(userId, displayName);
	}
}
