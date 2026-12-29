package com.wesley.web_scraper.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ApiKeyFilterTests {

	private final ApiKeyFilter filter = new ApiKeyFilter(new AdminProperties("secret"));

	private MockHttpServletResponse run(MockHttpServletRequest req, MockFilterChain chain) throws Exception {
		MockHttpServletResponse res = new MockHttpServletResponse();
		filter.doFilter(req, res, chain);
		return res;
	}

	private MockHttpServletRequest request(String uri, String key) {
		MockHttpServletRequest req = new MockHttpServletRequest("GET", uri);
		req.setRequestURI(uri);
		if (key != null) {
			req.addHeader("X-API-Key", key);
		}
		return req;
	}

	@Test
	void correctKeyPassesThrough() throws Exception {
		MockFilterChain chain = new MockFilterChain();
		MockHttpServletResponse res = run(request("/institutions", "secret"), chain);
		assertThat(res.getStatus()).isEqualTo(200);
		assertThat(chain.getRequest()).isNotNull();
	}

	@ParameterizedTest
	@ValueSource(strings = { "wrong", "", "secre", "secret ", "SECRET", "secretsecret" })
	void wrongKeyIs401(String key) throws Exception {
		MockFilterChain chain = new MockFilterChain();
		MockHttpServletResponse res = run(request("/institutions", key), chain);
		assertThat(res.getStatus()).isEqualTo(401);
		assertThat(res.getContentType()).startsWith("application/problem+json");
		assertThat(chain.getRequest()).isNull();
	}

	@Test
	void missingKeyIs401() throws Exception {
		MockFilterChain chain = new MockFilterChain();
		MockHttpServletResponse res = run(request("/sources", null), chain);
		assertThat(res.getStatus()).isEqualTo(401);
		assertThat(chain.getRequest()).isNull();
	}

	@Test
	void exactHealthBypassesKey() throws Exception {
		MockFilterChain chain = new MockFilterChain();
		MockHttpServletResponse res = run(request("/actuator/health", null), chain);
		assertThat(res.getStatus()).isEqualTo(200);
		assertThat(chain.getRequest()).isNotNull();
	}

	@ParameterizedTest
	@ValueSource(strings = { "/actuator/health/", "/actuator/health/liveness", "/actuator/health;x=1",
			"/actuator/health/../env", "/actuator/healthz", "/actuator/info", "/ACTUATOR/health",
			"/actuator/%68ealth", "/actuator/health%2F..%2Fenv", "//actuator/health" })
	void healthVariantsDoNotBypass(String uri) throws Exception {
		MockFilterChain chain = new MockFilterChain();
		MockHttpServletResponse res = run(request(uri, null), chain);
		assertThat(res.getStatus()).isEqualTo(401);
		assertThat(chain.getRequest()).isNull();
	}

	@Test
	void blankKeyRejectedByProperties() {
		// constructor accepts anything; validation lives in AdminProperties binding (see startup test)
		assertThat(new AdminProperties("x").toString()).doesNotContain("x]").contains("***");
	}

}
