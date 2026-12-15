package com.example.collectb.blockchain;

import java.time.Clock;
import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.example.collectb.blockchain.provider.ChainProvider;
import com.example.collectb.blockchain.provider.SandboxChainProvider;
import com.example.collectb.blockchain.provider.SandboxChainScenario;

/**
 * The sandbox chain (B-03, decision D-03), present only when {@code collectb.blockchain.provider=sandbox}, which
 * {@link SandboxChainProviderGuard} allows only in the development and test profiles. The scenario starts from the
 * properties below and can be changed at run time through the {@link SandboxChainScenario} bean. The service behind
 * {@code BlockchainPort} (B-04) is not part of this task, so there is no port bean yet.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "collectb.blockchain.provider", havingValue = "sandbox")
class SandboxChainConfiguration {

	@Bean
	SandboxChainScenario sandboxChainScenario(
			@Value("${collectb.blockchain.confirmations:3}") int confirmations,
			@Value("${collectb.blockchain.sandbox.block-time:PT0S}") String blockTime,
			@Value("${collectb.blockchain.sandbox.latency:PT0S}") String latency,
			@Value("${collectb.blockchain.sandbox.fail-next:0}") int failNext,
			@Value("${collectb.blockchain.sandbox.rejecting:false}") boolean rejecting) {
		return new SandboxChainScenario().requiredConfirmations(confirmations).blockTime(Duration.parse(blockTime))
				.latency(Duration.parse(latency)).failNext(failNext).rejecting(rejecting)
				.firstTokenNumber(System.currentTimeMillis());
	}

	@Bean
	ChainProvider sandboxChainProvider(SandboxChainScenario scenario) {
		return new SandboxChainProvider(Clock.systemUTC(), scenario);
	}
}
