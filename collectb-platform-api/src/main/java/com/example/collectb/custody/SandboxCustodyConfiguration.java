package com.example.collectb.custody;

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

import com.example.collectb.custody.provider.CustodyProvider;
import com.example.collectb.custody.provider.SandboxCustodyProvider;
import com.example.collectb.custody.provider.SandboxScenario;
import com.example.collectb.custody.service.CustodyPort;
import com.example.collectb.custody.service.CustodyService;

/**
 * The sandbox custody provider (K-03, decision D-03), present only when {@code collectb.custody.provider=sandbox},
 * which {@link SandboxCustodyProviderGuard} allows only in the development and test profiles. The scenario starts
 * from the properties below and can be changed at run time through the {@link SandboxScenario} bean.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "collectb.custody.provider", havingValue = "sandbox")
class SandboxCustodyConfiguration {

	@Bean
	SandboxScenario sandboxCustodyScenario(
			@Value("${collectb.custody.sandbox.confirm-after:PT0S}") String confirmAfter,
			@Value("${collectb.custody.sandbox.latency:PT0S}") String latency,
			@Value("${collectb.custody.sandbox.fail-next:0}") int failNext,
			@Value("${collectb.custody.sandbox.rejecting:false}") boolean rejecting) {
		return new SandboxScenario().confirmAfter(Duration.parse(confirmAfter)).latency(Duration.parse(latency)).failNext(failNext)
				.rejecting(rejecting);
	}

	@Bean
	CustodyProvider sandboxCustodyProvider(SandboxScenario scenario) {
		return new SandboxCustodyProvider(Clock.systemUTC(), scenario);
	}

	/** The wallet service on the sandbox provider; with no provider configured there is no CustodyPort bean. */
	@Bean
	CustodyPort custodyService(CustodyProvider provider, DataSource dataSource, PlatformTransactionManager txManager) {
		return new CustodyService(JdbcClient.create(dataSource), new TransactionTemplate(txManager), provider, "sandbox");
	}
}
