package com.example.collectb.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.example.collectb.audit.model.AuditAction;
import com.example.collectb.audit.model.AuditActor;
import com.example.collectb.audit.model.AuditEvent;
import com.example.collectb.audit.model.AuditOutcome;
import com.example.collectb.audit.model.AuditSource;
import com.example.collectb.audit.model.AuditState;
import com.example.collectb.audit.service.AuditWriter;

/** What an audit entry may hold, and that the writer can only add. */
class AuditModelTest {

	private static final AuditEvent EVENT = AuditEvent.of(AuditAction.USER_STATUS_CHANGED, AuditOutcome.SUCCESS,
			AuditActor.user(UUID.randomUUID()));

	@AfterEach
	void noRequest() {
		RequestContextHolder.resetRequestAttributes();
	}

	@Test
	void theWriterCanOnlyAdd() {
		assertThat(Arrays.stream(AuditWriter.class.getDeclaredMethods())
				.filter(method -> Modifier.isPublic(method.getModifiers()) && !method.isSynthetic())
				.map(method -> method.getName())).containsExactlyInAnyOrder("record", "recordAlone");
	}

	@ParameterizedTest
	@ValueSource(strings = {"someone@example.test", "two words", "", "line\nbreak",
			"eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIiwibmFtZSI6IkpvaG4ifQ.c2lnbmF0dXJl"})
	void whatIsNotAnIdOrAStateIsRefusedWithoutRepeatingIt(String value) {
		for (Runnable attempt : List.<Runnable>of(() -> EVENT.on("USER", value), () -> AuditActor.service(value),
				() -> AuditState.of("status", value))) {
			var refused = assertThatIllegalArgumentException().isThrownBy(attempt::run);
			if (!value.isEmpty()) {
				refused.withMessageNotContaining(value);
			}
		}
	}

	@Test
	void idsStatesAndPermissionsAreAccepted() {
		AuditState state = AuditState.of("permissions", List.of("USER:READ_ANY", "BRAND:READ_OWN")).and("status",
				"ACTIVE");

		assertThat(state.values()).containsEntry("permissions", List.of("BRAND:READ_OWN", "USER:READ_ANY"))
				.containsEntry("status", List.of("ACTIVE"));
		assertThat(EVENT.on("CLIENT", "collectb-collector").objectId()).isEqualTo("collectb-collector");
	}

	@Test
	void aStateHasALimit() {
		assertThatIllegalArgumentException()
				.isThrownBy(() -> AuditState.of("permissions", Collections.nCopies(301, "USER:READ_ANY")));
	}

	@Test
	void anActorHasAnIdExactlyWhenItIsKnown() {
		assertThat(AuditActor.unknown().id()).isNull();
		assertThatIllegalArgumentException().isThrownBy(() -> new AuditActor(AuditActor.Type.USER, null));
		assertThatIllegalArgumentException().isThrownBy(() -> new AuditActor(AuditActor.Type.UNKNOWN, "typed"));
	}

	@Test
	void aStrangeSourceIsCutNotRefused() {
		AuditSource source = new AuditSource("fe80::1%eth0", "a\nb\u0000\u00e9" + "x".repeat(500));

		assertThat(source.ip()).isEqualTo("fe80::1");
		assertThat(source.userAgent()).hasSize(200).startsWith("a?b??x");
		assertThat(new AuditSource("not an address", null).ip()).isNull();
	}

	@Test
	void theSourceIsTheCurrentRequest() {
		RequestAuditSourceProvider provider = new RequestAuditSourceProvider();
		assertThat(provider.current()).isEqualTo(AuditSource.NONE);

		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setRemoteAddr("192.0.2.7");
		request.addHeader("User-Agent", "Test/1.0");
		request.addHeader("X-Forwarded-For", "198.51.100.9");
		RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));

		assertThat(provider.current()).isEqualTo(new AuditSource("192.0.2.7", "Test/1.0"));
	}
}
