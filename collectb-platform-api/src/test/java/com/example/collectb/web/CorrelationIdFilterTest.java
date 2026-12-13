package com.example.collectb.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import jakarta.servlet.ServletException;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.example.collectb.outbox.model.CorrelationId;

/** E-01: every request has a correlation id that the server chose. */
class CorrelationIdFilterTest {

	private final CorrelationIdFilter filter = new CorrelationIdFilter();

	@Test
	void theRequestRunsUnderANewIdThatIsReturnedAndThenForgotten() throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest();
		String chosen = UUID.randomUUID().toString();
		request.addHeader(CorrelationIdFilter.HEADER, chosen);
		MockHttpServletResponse response = new MockHttpServletResponse();
		String[] during = new String[1];

		filter.doFilter(request, response, (req, res) -> during[0] = MDC.get(CorrelationId.MDC_KEY));

		assertThat(during[0]).isNotNull().isNotEqualTo(chosen)
				.isEqualTo(response.getHeader(CorrelationIdFilter.HEADER));
		assertThat(MDC.get(CorrelationId.MDC_KEY)).isNull();
	}

	@Test
	void theIdIsForgottenWhenTheRequestFails() {
		assertThatThrownBy(() -> filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(),
				(req, res) -> {
					throw new ServletException("boom");
				})).isInstanceOf(ServletException.class);
		assertThat(MDC.get(CorrelationId.MDC_KEY)).isNull();
	}
}
