package com.example.collectb.blockchain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import static org.mockito.Mockito.mock;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.transaction.PlatformTransactionManager;

import com.example.collectb.blockchain.provider.ChainProvider;
import com.example.collectb.blockchain.provider.SandboxChainScenario;
import com.example.collectb.blockchain.service.BlockchainPort;

/** B-03: the sandbox chain cannot run in production, and exists only when asked for. */
class SandboxChainProviderGuardTest {

	private static void check(String profile, String provider) {
		MockEnvironment environment = new MockEnvironment();
		if (profile != null) {
			environment.setActiveProfiles(profile.split(","));
		}
		if (provider != null) {
			environment.setProperty("collectb.blockchain.provider", provider);
		}
		SandboxChainProviderGuard guard = new SandboxChainProviderGuard();
		guard.setEnvironment(environment);
		guard.postProcessBeanFactory(null);
	}

	@Test
	void productionRefusesTheSandboxChain() {
		for (String profile : new String[] { "prod", "production", "Prod", "development,PRODUCTION" }) {
			assertThatThrownBy(() -> check(profile, "sandbox")).isInstanceOf(IllegalStateException.class);
		}
		assertThatThrownBy(() -> check("prod", " SANDBOX ")).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> check("staging", "sandbox")).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> check(null, "sandbox")).isInstanceOf(IllegalStateException.class);
		assertThatCode(() -> check("prod", null)).doesNotThrowAnyException();
		assertThatCode(() -> check("development", "sandbox")).doesNotThrowAnyException();
		assertThatCode(() -> check("test", "sandbox")).doesNotThrowAnyException();
		assertThatCode(() -> check("Development", " Sandbox ")).doesNotThrowAnyException();
	}

	@Test
	void aContextWithTheGuardAndTheSandboxChainRefusesToStartInProduction() {
		ApplicationContextRunner runner = new ApplicationContextRunner()
				.withBean(DataSource.class, () -> mock(DataSource.class))
				.withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
				.withUserConfiguration(SandboxChainProviderGuard.class, SandboxChainConfiguration.class)
				.withPropertyValues("collectb.blockchain.provider=sandbox");
		runner.withPropertyValues("spring.profiles.active=prod").run(context -> assertThat(context).hasFailed());
		runner.withPropertyValues("spring.profiles.active=development").run(context -> assertThat(context).hasNotFailed());
	}

	@Test
	void theChainBeanExistsOnlyWhenSandboxIsSelected() {
		ApplicationContextRunner runner = new ApplicationContextRunner()
				.withBean(DataSource.class, () -> mock(DataSource.class))
				.withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
				.withUserConfiguration(SandboxChainConfiguration.class);
		runner.run(context -> {
			assertThat(context).doesNotHaveBean(ChainProvider.class);
			assertThat(context).doesNotHaveBean(BlockchainPort.class);
		});
		runner.withPropertyValues("collectb.blockchain.provider=sandbox", "collectb.blockchain.confirmations=5",
				"collectb.blockchain.sandbox.block-time=PT5S", "collectb.blockchain.sandbox.fail-next=1")
				.run(context -> {
					assertThat(context).hasSingleBean(ChainProvider.class);
					assertThat(context).hasSingleBean(SandboxChainScenario.class);
					assertThat(context).hasSingleBean(BlockchainPort.class);
				});
	}
}
