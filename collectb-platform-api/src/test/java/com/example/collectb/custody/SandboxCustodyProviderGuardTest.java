package com.example.collectb.custody;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;

import com.example.collectb.custody.provider.CustodyProvider;
import com.example.collectb.custody.provider.SandboxScenario;

/** K-03, AC2: the sandbox provider cannot run in production, and exists only when asked for. */
class SandboxCustodyProviderGuardTest {

	private static void check(String profile, String provider) {
		MockEnvironment environment = new MockEnvironment();
		if (profile != null) {
			environment.setActiveProfiles(profile.split(","));
		}
		if (provider != null) {
			environment.setProperty("collectb.custody.provider", provider);
		}
		SandboxCustodyProviderGuard guard = new SandboxCustodyProviderGuard();
		guard.setEnvironment(environment);
		guard.postProcessBeanFactory(null);
	}

	@Test
	void productionRefusesTheSandboxProvider() {
		for (String profile : new String[] { "prod", "production" }) {
			assertThatThrownBy(() -> check(profile, "sandbox")).isInstanceOf(IllegalStateException.class);
			assertThatThrownBy(() -> check(profile, " SANDBOX ")).isInstanceOf(IllegalStateException.class);
			assertThatCode(() -> check(profile, null)).doesNotThrowAnyException();
		}
		assertThatThrownBy(() -> check("staging", "sandbox")).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> check(null, "sandbox")).isInstanceOf(IllegalStateException.class);
		assertThatCode(() -> check("development", "sandbox")).doesNotThrowAnyException();
		assertThatCode(() -> check("test", "sandbox")).doesNotThrowAnyException();
		assertThatThrownBy(() -> check("Prod", "sandbox")).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> check("development,PRODUCTION", "sandbox")).isInstanceOf(IllegalStateException.class);
		assertThatCode(() -> check("Development", " Sandbox ")).doesNotThrowAnyException();
	}

	@Test
	void theProviderBeanExistsOnlyWhenSandboxIsSelected() {
		ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(SandboxCustodyConfiguration.class);
		runner.run(context -> assertThat(context).doesNotHaveBean(CustodyProvider.class));
		runner.withPropertyValues("collectb.custody.provider=sandbox", "collectb.custody.sandbox.confirm-after=PT5S",
				"collectb.custody.sandbox.fail-next=1").run(context -> {
					assertThat(context).hasSingleBean(CustodyProvider.class);
					assertThat(context).hasSingleBean(SandboxScenario.class);
				});
	}
}
