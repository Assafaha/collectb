package com.example.collectb.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.example.collectb.catalog.service.MediaStoragePort;

/** The dev adapter exists only when explicitly enabled, and never under a production profile. */
class MediaStorageWiringTest {

	@TempDir
	Path root;

	private ApplicationContextRunner runner() {
		return new ApplicationContextRunner().withUserConfiguration(LocalFileSystemMediaStorageAdapter.class);
	}

	@Test
	void noAdapterWithoutTheProperty() {
		runner().run(context -> assertThat(context).doesNotHaveBean(MediaStoragePort.class));
		runner().withPropertyValues("collectb.media.storage.type=s3")
				.run(context -> assertThat(context).doesNotHaveBean(MediaStoragePort.class));
	}

	@Test
	void localAdapterWhenEnabled() {
		runner().withPropertyValues("collectb.media.storage.type=local",
						"collectb.media.storage.local.root=" + root, "spring.profiles.active=development")
				.run(context -> assertThat(context.getBean(MediaStoragePort.class))
						.isInstanceOf(LocalFileSystemMediaStorageAdapter.class));
	}

	@Test
	void enablingItUnderProductionFailsStartup() {
		for (String profile : new String[] {"prod", "production", "staging", "development,prod"}) {
			runner().withPropertyValues("collectb.media.storage.type=local",
							"collectb.media.storage.local.root=" + root, "spring.profiles.active=" + profile)
					.run(context -> {
						assertThat(context).hasFailed();
						assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("never Production");
					});
		}
	}
}
