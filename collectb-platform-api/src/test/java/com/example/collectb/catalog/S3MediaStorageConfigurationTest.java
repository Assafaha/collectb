package com.example.collectb.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.example.collectb.catalog.service.MediaStoragePort;

import software.amazon.awssdk.services.s3.S3Client;

/**
 * Selection and fail-fast validation of the media storage settings. The S3 client is only built, never called, so
 * no AWS account or credentials are involved.
 */
class S3MediaStorageConfigurationTest {

	private ApplicationContextRunner runner() {
		return new ApplicationContextRunner().withUserConfiguration(S3MediaStorageConfiguration.class,
				MediaStorageSelectionGuard.class, LocalFileSystemMediaStorageAdapter.class);
	}

	@Test
	void s3BeansExistOnlyWhenTheTypeIsS3() {
		runner().withPropertyValues("collectb.media.storage.type=s3", "collectb.media.storage.s3.bucket=media-bucket",
						"collectb.media.storage.s3.region=eu-west-1", "spring.profiles.active=development")
				.run(context -> {
					assertThat(context).hasNotFailed();
					assertThat(context).hasSingleBean(S3Client.class);
					assertThat(context.getBean(MediaStoragePort.class)).isInstanceOf(S3MediaStorageAdapter.class);
				});
		for (String type : new String[] {"none", "local"}) {
			runner().withPropertyValues("collectb.media.storage.type=" + type, "collectb.media.storage.local.root="
							+ System.getProperty("java.io.tmpdir"), "spring.profiles.active=development")
					.run(context -> assertThat(context).doesNotHaveBean(S3Client.class));
		}
		runner().withPropertyValues("spring.profiles.active=development")
				.run(context -> assertThat(context).doesNotHaveBean(MediaStoragePort.class));
	}

	@Test
	void incompleteS3SettingsFailStartupWithAClearMessage() {
		runner().withPropertyValues("collectb.media.storage.type=s3", "collectb.media.storage.s3.region=eu-west-1",
						"spring.profiles.active=development")
				.run(context -> {
					assertThat(context).hasFailed();
					assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("s3.bucket is required");
				});
		runner().withPropertyValues("collectb.media.storage.type=s3", "collectb.media.storage.s3.bucket=media-bucket",
						"spring.profiles.active=development")
				.run(context -> {
					assertThat(context).hasFailed();
					assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("s3.region is required");
				});
		for (String bad : new String[] {"collectb.media.storage.s3.presign-ttl=PT2H",
				"collectb.media.storage.s3.max-upload-bytes=0", "collectb.media.storage.s3.key-prefix=/abs",
				"collectb.media.storage.s3.key-prefix=a b/", "collectb.media.storage.s3.cloudfront-domain=https://x.net/"}) {
			runner().withPropertyValues("collectb.media.storage.type=s3", "collectb.media.storage.s3.bucket=media-bucket",
							"collectb.media.storage.s3.region=eu-west-1", "spring.profiles.active=development", bad)
					.run(context -> assertThat(context).as(bad).hasFailed());
		}
	}

	@Test
	void anEndpointOverrideIsAllowedOnlyInDevelopment() {
		String[] s3 = {"collectb.media.storage.type=s3", "collectb.media.storage.s3.bucket=media-bucket",
				"collectb.media.storage.s3.region=eu-west-1",
				"collectb.media.storage.s3.endpoint-override=http://localhost:4566"};
		runner().withPropertyValues(s3).withPropertyValues("spring.profiles.active=development")
				.run(context -> assertThat(context).hasNotFailed());
		runner().withPropertyValues(s3).withPropertyValues("spring.profiles.active=staging").run(context -> {
			assertThat(context).hasFailed();
			assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("endpoint-override");
		});
		runner().withPropertyValues(s3).withPropertyValues("spring.profiles.active=development,prod",
				"collectb.media.storage.s3.cloudfront-domain=d111.cloudfront.net").run(context -> {
					assertThat(context).hasFailed();
					assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("endpoint-override");
				});
	}

	@Test
	void productionRequiresS3AndACloudFrontDomain() {
		String[] s3 = {"collectb.media.storage.type=s3", "collectb.media.storage.s3.bucket=media-bucket",
				"collectb.media.storage.s3.region=eu-west-1"};
		runner().withPropertyValues(s3).withPropertyValues("spring.profiles.active=prod").run(context -> {
			assertThat(context).hasFailed();
			assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("cloudfront-domain is required");
		});
		for (String profile : new String[] {"prod", "production"}) {
			runner().withPropertyValues(s3).withPropertyValues("spring.profiles.active=" + profile,
							"collectb.media.storage.s3.cloudfront-domain=d111.cloudfront.net")
					.run(context -> assertThat(context).hasNotFailed());
		}
		for (String type : new String[] {"local", "none"}) {
			runner().withPropertyValues("collectb.media.storage.type=" + type, "spring.profiles.active=prod")
					.run(context -> {
						assertThat(context).hasFailed();
						assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("requires "
								+ "collectb.media.storage.type=s3");
					});
		}
		// no type at all behaves like 'none': production must not start without verified storage
		runner().withPropertyValues("spring.profiles.active=production").run(context -> assertThat(context).hasFailed());
	}

	@Test
	void anUnknownTypeFailsStartupInsteadOfSilentlyDisablingStorage() {
		runner().withPropertyValues("collectb.media.storage.type=s33", "spring.profiles.active=development")
				.run(context -> {
					assertThat(context).hasFailed();
					assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("must be one of");
				});
	}
}
