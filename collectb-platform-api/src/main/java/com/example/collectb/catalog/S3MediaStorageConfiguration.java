package com.example.collectb.catalog;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * Creates the S3 client, presigner and adapter only when {@code collectb.media.storage.type=s3}. No credentials are
 * configured here: the SDK's default provider chain (environment, role) is used, and nothing contacts AWS at startup.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "collectb.media.storage.type", havingValue = "s3")
@EnableConfigurationProperties(S3MediaStorageProperties.class)
class S3MediaStorageConfiguration {

	@Bean(destroyMethod = "close")
	S3Client s3MediaStorageClient(S3MediaStorageProperties properties, Environment environment) {
		properties.validate(environment);
		S3ClientBuilder builder = S3Client.builder().region(Region.of(properties.region()))
				.httpClientBuilder(UrlConnectionHttpClient.builder());
		if (properties.endpointOverride() != null) {
			builder.endpointOverride(properties.endpointOverride()).forcePathStyle(true);
		}
		return builder.build();
	}

	@Bean(destroyMethod = "close")
	S3Presigner s3MediaStoragePresigner(S3MediaStorageProperties properties, Environment environment) {
		properties.validate(environment);
		S3Presigner.Builder builder = S3Presigner.builder().region(Region.of(properties.region()));
		if (properties.endpointOverride() != null) {
			builder.endpointOverride(properties.endpointOverride())
					.serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build());
		}
		return builder.build();
	}

	@Bean
	S3MediaStorageAdapter s3MediaStorageAdapter(S3Client s3MediaStorageClient, S3Presigner s3MediaStoragePresigner,
			S3MediaStorageProperties properties, Environment environment) {
		properties.validate(environment);
		return new S3MediaStorageAdapter(s3MediaStorageClient, s3MediaStoragePresigner, properties);
	}
}
