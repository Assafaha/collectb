package com.example.collectb.blockchain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;

import com.example.collectb.blockchain.provider.ChainProvider;
import com.example.collectb.blockchain.provider.SandboxChainScenario;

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
				.withUserConfiguration(SandboxChainProviderGuard.class, SandboxChainConfiguration.class)
				.withPropertyValues("collectb.blockchain.provider=sandbox");
		runner.withPropertyValues("spring.profiles.active=prod").run(context -> assertThat(context).hasFailed());
		runner.withPropertyValues("spring.profiles.active=development").run(context -> assertThat(context).hasNotFailed());
	}

	@Test
	void theChainBeanExistsOnlyWhenSandboxIsSelected() {
		ApplicationContextRunner runner = new ApplicationContextRunner()
				.withUserConfiguration(SandboxChainConfiguration.class);
		runner.run(context -> assertThat(context).doesNotHaveBean(ChainProvider.class));
		runner.withPropertyValues("collectb.blockchain.provider=sandbox", "collectb.blockchain.confirmations=5",
				"collectb.blockchain.sandbox.block-time=PT5S", "collectb.blockchain.sandbox.fail-next=1")
				.run(context -> {
					assertThat(context).hasSingleBean(ChainProvider.class);
					assertThat(context).hasSingleBean(SandboxChainScenario.class);
				});
	}
}
