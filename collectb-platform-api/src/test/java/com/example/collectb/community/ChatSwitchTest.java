package com.example.collectb.community;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.RestController;

/** The community is off unless somebody switches it on: every one of its endpoints, also those added later. */
class ChatSwitchTest {

	@ConditionalOnProperty("collectb.community.enabled")
	static class Switched {
	}

	@Test
	void everyControllerHangsOnTheSwitch() {
		var scanner = new ClassPathScanningCandidateComponentProvider(false);
		scanner.setEnvironment(new MockEnvironment().withProperty("collectb.community.enabled", "true"));
		scanner.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
		List<Class<?>> controllers = scanner.findCandidateComponents("com.example.collectb.community").stream()
				.<Class<?>>map(found -> ClassUtils.resolveClassName(found.getBeanClassName(), null)).toList();
		assertThat(controllers).hasSizeGreaterThanOrEqualTo(4).allSatisfy(controller -> {
			ConditionalOnProperty condition = controller.getAnnotation(ConditionalOnProperty.class);
			assertThat(condition).as(controller.getSimpleName()).isNotNull();
			assertThat(Stream.of(condition.value(), condition.name()).flatMap(Arrays::stream))
					.containsExactly("collectb.community.enabled");
			assertThat(condition.matchIfMissing()).isFalse();
		});
	}

	@Test
	void theSwitchIsOffUnlessSet() {
		var runner = new ApplicationContextRunner().withUserConfiguration(Switched.class);
		runner.run(context -> assertThat(context).doesNotHaveBean(Switched.class));
		runner.withPropertyValues("collectb.community.enabled=false")
				.run(context -> assertThat(context).doesNotHaveBean(Switched.class));
		runner.withPropertyValues("collectb.community.enabled=true")
				.run(context -> assertThat(context).hasSingleBean(Switched.class));
	}
}
