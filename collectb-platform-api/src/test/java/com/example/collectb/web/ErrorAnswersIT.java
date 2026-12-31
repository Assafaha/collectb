package com.example.collectb.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.core.MethodParameter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.example.collectb.PostgresTestcontainerConfiguration;

/** SEC-04: whatever a link puts into any GET address of the API, a browser gets neither HTML nor the text back. */
@SpringBootTest(properties = { "collectb.community.enabled=true", "collectb.market.enabled=true" })
@AutoConfigureMockMvc
@Import(PostgresTestcontainerConfiguration.class)
class ErrorAnswersIT {

	private static final String MARKUP = "%3Cimg%20src%3Dx%20onerror%3Dalert(1)%3E";
	private static final String ID = "00000000-0000-4000-8000-000000000001";

	@Autowired
	private MockMvc mvc;
	@Autowired
	private JdbcTemplate jdbc;
	@Autowired
	private RequestMappingHandlerMapping requestMappingHandlerMapping;

	@Test
	void noGetAddressRepeatsWhatWasSentOrAnswersInHtml() throws Exception {
		List<String> addresses = new ArrayList<>();
		for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : requestMappingHandlerMapping.getHandlerMethods()
				.entrySet()) {
			if (entry.getKey().getMethodsCondition().getMethods().contains(RequestMethod.GET)) {
				for (String path : entry.getKey().getPatternValues()) {
					if (path.startsWith("/api/")) {
						addresses.addAll(crafted(path, entry.getValue()));
					}
				}
			}
		}
		assertThat(addresses).as("addresses with a value in them").hasSizeGreaterThan(40);

		List<String> wrong = new ArrayList<>();
		int refused = 0;
		for (String address : addresses) {
			for (String accept : List.of("text/html", "image/svg+xml,application/xhtml+xml")) {
				MockHttpServletResponse response = mvc.perform(get(URI.create(address)).accept(accept.split(","))
						.with(everything())).andReturn().getResponse();
				String type = String.valueOf(response.getContentType());
				boolean repeats = response.getContentAsString().contains("<img");
				if (type.contains("html") || type.contains("svg") || repeats && !type.startsWith("application/json")
						|| response.getContentAsString().contains("com.example") || response.getStatus() >= 500) {
					wrong.add(address + " -> " + response.getStatus() + " " + type + " " + response.getContentAsString());
				}
				refused += response.getStatus() == 400 ? 1 : 0;
			}
		}
		assertThat(wrong).isEmpty();
		assertThat(refused).as("the values did reach the endpoints").isGreaterThan(40);
	}

	@Test
	void aTextAnswerIsPlainAndJsonStaysJson() throws Exception {
		MockHttpServletResponse text = mvc.perform(get("/api/v1/brands/" + ID).accept("text/html").with(everything()))
				.andReturn().getResponse();
		assertThat(text.getStatus()).isEqualTo(404);
		assertThat(text.getContentType()).isEqualToIgnoringCase("text/plain;charset=UTF-8");
		assertThat(mvc.perform(get("/api/v1/brands").accept("application/json").with(everything())).andReturn()
				.getResponse().getContentType()).startsWith("application/json");
	}

	/** One address per value the endpoint takes, with markup in that value and something harmless in the others. */
	private static List<String> crafted(String path, HandlerMethod method) {
		List<String> result = new ArrayList<>();
		List<String> inPath = java.util.regex.Pattern.compile("\\{([^}]+)}").matcher(path).results()
				.map(match -> match.group(0)).toList();
		for (String variable : inPath) {
			result.add(path.replace(variable, MARKUP).replaceAll("\\{[^}]+}", ID));
		}
		for (MethodParameter parameter : method.getMethodParameters()) {
			RequestParam annotation = parameter.getParameterAnnotation(RequestParam.class);
			if (annotation != null) {
				parameter.initParameterNameDiscovery(new org.springframework.core.DefaultParameterNameDiscoverer());
				String name = annotation.name().isEmpty() ? parameter.getParameterName() : annotation.name();
				result.add(path.replaceAll("\\{[^}]+}", ID) + "?" + name + "=" + MARKUP);
			}
		}
		return result;
	}

	/** Somebody whom no permission check stops, so that the values get as far as possible. */
	private RequestPostProcessor everything() {
		String admin = jdbc.queryForObject("SELECT user_id::text FROM platform_user WHERE email = 'padmin@example.com'",
				String.class);
		return jwt().jwt(token -> token.subject(admin).claim("user_id", admin).claim("scopes",
				List.of(Map.of("role", "PLATFORM_ADMIN", "scope_type", "PLATFORM", "scope_id", ""),
						Map.of("role", "BRAND_ADMIN", "scope_type", "BRAND", "scope_id", ID))))
				.authorities(jdbc.queryForList("SELECT permission_key FROM permission", String.class).stream()
						.map(SimpleGrantedAuthority::new).toArray(SimpleGrantedAuthority[]::new));
	}
}
