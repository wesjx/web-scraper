package com.wesley.web_scraper.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.jayway.jsonpath.JsonPath;
import com.wesley.web_scraper.FakeDnsConfiguration;
import com.wesley.web_scraper.TestcontainersConfiguration;

@Import({ TestcontainersConfiguration.class, FakeDnsConfiguration.class })
@SpringBootTest
@AutoConfigureMockMvc
class AdminApiValidationTests {

	@Autowired
	private MockMvc mvc;

	private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder b) {
		return b.header("X-API-Key", "test-admin-key").contentType(MediaType.APPLICATION_JSON);
	}

	private String create(String path, String body) throws Exception {
		return mvc.perform(auth(post(path)).content(body)).andExpect(status().isCreated()).andReturn().getResponse()
				.getContentAsString();
	}

	@ParameterizedTest
	@ValueSource(strings = { "{}", "{\"name\":null}", "{\"name\":\"\"}", "{\"name\":\"   \"}", "not json", "[]" })
	void invalidInstitutionBodyReturns400(String body) throws Exception {
		mvc.perform(auth(post("/institutions")).content(body)).andExpect(status().isBadRequest());
	}

	@Test
	void institutionNameOver255Returns400() throws Exception {
		mvc.perform(auth(post("/institutions")).content("{\"name\":\"" + "a".repeat(256) + "\"}"))
				.andExpect(status().isBadRequest());
	}

	@Test
	void sourceWithNullInstitutionIdReturns400() throws Exception {
		mvc.perform(auth(post("/sources")).content("{\"url\":\"https://a.com\"}")).andExpect(status().isBadRequest());
		mvc.perform(auth(post("/sources")).content("{\"institutionId\":null,\"url\":\"https://a.com\"}"))
				.andExpect(status().isBadRequest());
	}

	@Test
	void sourceWithNullOrBlankUrlReturns400() throws Exception {
		mvc.perform(auth(post("/sources")).content("{\"institutionId\":1,\"url\":null}"))
				.andExpect(status().isBadRequest());
		mvc.perform(auth(post("/sources")).content("{\"institutionId\":1,\"url\":\"   \"}"))
				.andExpect(status().isBadRequest());
	}

	@ParameterizedTest
	@ValueSource(strings = { "javascript:alert(1)", "https://user:pw@example.com", "https:///x", "file:///etc/passwd" })
	void unsafeUrlsReturn400(String url) throws Exception {
		String inst = create("/institutions", "{\"name\":\"U " + UUID.randomUUID() + "\"}");
		long id = ((Number) JsonPath.read(inst, "$.id")).longValue();
		mvc.perform(auth(post("/sources")).content("{\"institutionId\":" + id + ",\"url\":\"" + url + "\"}"))
				.andExpect(status().isBadRequest());
	}

	@Test
	void sourceUrlOver2048Returns400() throws Exception {
		String inst = create("/institutions", "{\"name\":\"L " + UUID.randomUUID() + "\"}");
		long id = ((Number) JsonPath.read(inst, "$.id")).longValue();
		mvc.perform(auth(post("/sources"))
				.content("{\"institutionId\":" + id + ",\"url\":\"https://a.com/" + "x".repeat(2100) + "\"}"))
				.andExpect(status().isBadRequest());
	}

	@Test
	void patchWithNullActiveOrBadBodyReturns400() throws Exception {
		mvc.perform(auth(patch("/sources/1")).content("{\"active\":null}")).andExpect(status().isBadRequest());
		mvc.perform(auth(patch("/sources/1")).content("{\"active\":\"maybe\"}")).andExpect(status().isBadRequest());
	}

	@Test
	void patchUnknownIdReturns404() throws Exception {
		mvc.perform(auth(patch("/sources/987654321")).content("{\"active\":true}")).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.status").value(404));
	}

	@Test
	void nonNumericIdsReturn400() throws Exception {
		mvc.perform(auth(get("/institutions/abc"))).andExpect(status().isBadRequest());
		mvc.perform(auth(get("/sources")).param("institutionId", "abc")).andExpect(status().isBadRequest());
	}

	@Test
	void locationHeadersPointToWorkingResources() throws Exception {
		String name = "Loc " + UUID.randomUUID();
		var res = mvc.perform(auth(post("/institutions")).content("{\"name\":\"" + name + "\"}"))
				.andExpect(status().isCreated()).andReturn().getResponse();
		String loc = res.getHeader("Location");
		mvc.perform(auth(get(loc))).andExpect(status().isOk()).andExpect(jsonPath("$.name").value(name));
		long instId = ((Number) JsonPath.read(res.getContentAsString(), "$.id")).longValue();

		var sres = mvc.perform(auth(post("/sources"))
				.content("{\"institutionId\":" + instId + ",\"url\":\"https://loc.example/" + UUID.randomUUID() + "\"}"))
				.andExpect(status().isCreated()).andReturn().getResponse();
		String sloc = sres.getHeader("Location");
		long sid = ((Number) JsonPath.read(sres.getContentAsString(), "$.id")).longValue();
		org.assertj.core.api.Assertions.assertThat(sloc).endsWith("/sources/" + sid);
		// no GET /sources/{id}: only assert the path is the resource's own (PATCH works on it)
		mvc.perform(auth(patch(sloc)).content("{\"active\":false}")).andExpect(status().isOk());
	}

	@Test
	void sourcesFilterReturnsOnlyThatInstitutionsSources() throws Exception {
		long a = ((Number) JsonPath.read(create("/institutions", "{\"name\":\"FA " + UUID.randomUUID() + "\"}"), "$.id"))
				.longValue();
		long b = ((Number) JsonPath.read(create("/institutions", "{\"name\":\"FB " + UUID.randomUUID() + "\"}"), "$.id"))
				.longValue();
		create("/sources", "{\"institutionId\":" + a + ",\"url\":\"https://fa.example/" + UUID.randomUUID() + "\"}");
		create("/sources", "{\"institutionId\":" + a + ",\"url\":\"https://fa.example/" + UUID.randomUUID() + "\"}");
		create("/sources", "{\"institutionId\":" + b + ",\"url\":\"https://fb.example/" + UUID.randomUUID() + "\"}");
		mvc.perform(auth(get("/sources")).param("institutionId", String.valueOf(a))).andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(2))
				.andExpect(jsonPath("$[?(@.institutionId!=" + a + ")]").isEmpty());
		mvc.perform(auth(get("/sources")).param("institutionId", String.valueOf(b)))
				.andExpect(jsonPath("$.length()").value(1));
	}

	@Test
	void conflictBodyIsGenericProblemDetail() throws Exception {
		String name = "Cf " + UUID.randomUUID();
		create("/institutions", "{\"name\":\"" + name + "\"}");
		mvc.perform(auth(post("/institutions")).content("{\"name\":\"" + name + "\"}"))
				.andExpect(status().isConflict()).andExpect(jsonPath("$.status").value(409));
	}

	@org.junit.jupiter.params.ParameterizedTest
	@ValueSource(strings = { "http://127.0.0.1/x", "http://169.254.169.254/latest/meta-data", "http://10.0.0.5/",
			"http://[::1]/", "http://[::ffff:127.0.0.1]/" })
	void privateSourceUrlReturns400(String url) throws Exception {
		String inst = create("/institutions", "{\"name\":\"Ssrf " + UUID.randomUUID() + "\"}");
		long id = ((Number) JsonPath.read(inst, "$.id")).longValue();
		mvc.perform(auth(post("/sources")).content("{\"institutionId\":" + id + ",\"url\":\"" + url + "\"}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("non-public")));
	}

}
