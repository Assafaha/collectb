package com.example.collectb.blockchain;

import java.time.Clock;
import java.time.Duration;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.collectb.blockchain.provider.ChainProvider;
import com.example.collectb.blockchain.provider.SandboxChainProvider;
import com.example.collectb.blockchain.provider.SandboxChainScenario;
import com.example.collectb.blockchain.service.BlockchainReconciler;
import com.example.collectb.blockchain.service.BlockchainService;

/**
 * The sandbox chain (B-03, decision D-03), present only when {@code collectb.blockchain.provider=sandbox}, which
 * {@link SandboxChainProviderGuard} allows only in the development and test profiles. The scenario starts from the
 * properties below and can be changed at run time through the {@link SandboxChainScenario} bean. The service behind
 * {@code BlockchainPort} (B-04) runs on it, so the port bean exists only with the sandbox chain.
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

	/** The mint service on the sandbox chain: the only BlockchainPort bean, and the type the reconciler needs. */
	@Bean
	BlockchainService blockchainService(ChainProvider provider, DataSource dataSource,
			PlatformTransactionManager txManager, @Value("${collectb.blockchain.confirmations:3}") int confirmations) {
		return new BlockchainService(JdbcClient.create(dataSource), new TransactionTemplate(txManager), provider,
				confirmations);
	}

	@Bean
	BlockchainReconciler blockchainReconciler(ChainProvider provider, DataSource dataSource,
			PlatformTransactionManager txManager, BlockchainService service,
			org.springframework.beans.factory.ObjectProvider<com.example.collectb.blockchain.service.MintResendPolicy> resendPolicy) {
		return new BlockchainReconciler(JdbcClient.create(dataSource), new TransactionTemplate(txManager), provider,
				service, resendPolicy.getIfAvailable(() -> adcIds -> true));
	}
}
