package com.wesley.web_scraper.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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

import com.wesley.web_scraper.FakeDnsConfiguration;
import com.wesley.web_scraper.TestcontainersConfiguration;
import com.jayway.jsonpath.JsonPath;

@Import({ TestcontainersConfiguration.class, FakeDnsConfiguration.class })
@SpringBootTest
@AutoConfigureMockMvc
class AdminApiIntegrationTests {

	private static final String KEY = "test-admin-key";

	@Autowired
	private MockMvc mvc;

	private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder b) {
		return b.header("X-API-Key", KEY).contentType(MediaType.APPLICATION_JSON);
	}

	private long createInstitution(String name) throws Exception {
		String body = mvc.perform(auth(post("/institutions")).content("{\"name\":\"" + name + "\"}"))
				.andExpect(status().isCreated())
				.andExpect(header().string("Location", org.hamcrest.Matchers.startsWith("/institutions/")))
				.andReturn().getResponse().getContentAsString();
		return ((Number) JsonPath.read(body, "$.id")).longValue();
	}

	private String uniqueUrl() {
		return "https://example.com/" + UUID.randomUUID();
	}

	@Test
	void createAndListInstitutions() throws Exception {
		String name = "Inst " + UUID.randomUUID();
		long id = createInstitution(name);
		mvc.perform(auth(get("/institutions/" + id))).andExpect(status().isOk())
				.andExpect(jsonPath("$.name").value(name));
		mvc.perform(auth(get("/institutions"))).andExpect(status().isOk())
				.andExpect(jsonPath("$[?(@.id==" + id + ")]").exists());
	}

	@Test
	void duplicateInstitutionReturns409() throws Exception {
		String name = "Dup " + UUID.randomUUID();
		createInstitution(name);
		mvc.perform(auth(post("/institutions")).content("{\"name\":\"" + name + "\"}"))
				.andExpect(status().isConflict());
	}

	@Test
	void blankInstitutionNameReturns400() throws Exception {
		mvc.perform(auth(post("/institutions")).content("{\"name\":\"  \"}")).andExpect(status().isBadRequest());
	}

	@Test
	void unknownInstitutionReturns404() throws Exception {
		mvc.perform(auth(get("/institutions/999999"))).andExpect(status().isNotFound());
		mvc.perform(auth(post("/sources")).content("{\"institutionId\":999999,\"url\":\"https://a.com\"}"))
				.andExpect(status().isNotFound());
	}

	@Test
	void createListFilterAndDuplicateSources() throws Exception {
		long inst = createInstitution("Src " + UUID.randomUUID());
		long other = createInstitution("Other " + UUID.randomUUID());
		String url = uniqueUrl();
		String body = "{\"institutionId\":" + inst + ",\"url\":\"  " + url + "  \"}";
		mvc.perform(auth(post("/sources")).content(body)).andExpect(status().isCreated())
				.andExpect(header().exists("Location"))
				.andExpect(jsonPath("$.url").value(url))
				.andExpect(jsonPath("$.active").value(true));
		mvc.perform(auth(post("/sources")).content(body)).andExpect(status().isConflict());
		mvc.perform(auth(get("/sources")).param("institutionId", String.valueOf(inst)))
				.andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));
		mvc.perform(auth(get("/sources")).param("institutionId", String.valueOf(other)))
				.andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
		mvc.perform(auth(get("/sources"))).andExpect(status().isOk());
	}

	@ParameterizedTest
	@ValueSource(strings = { "ftp://example.com/x", "/relative/path", "example.com", "https://", "" })
	void invalidSourceUrlReturns400(String url) throws Exception {
		long inst = createInstitution("Bad " + UUID.randomUUID());
		mvc.perform(auth(post("/sources")).content("{\"institutionId\":" + inst + ",\"url\":\"" + url + "\"}"))
				.andExpect(status().isBadRequest());
	}

	@Test
	void missingUrlReturns400() throws Exception {
		long inst = createInstitution("NoUrl " + UUID.randomUUID());
		mvc.perform(auth(post("/sources")).content("{\"institutionId\":" + inst + "}"))
				.andExpect(status().isBadRequest());
	}

	@Test
	void deactivateAndReactivateSource() throws Exception {
		long inst = createInstitution("Toggle " + UUID.randomUUID());
		String created = mvc.perform(auth(post("/sources"))
				.content("{\"institutionId\":" + inst + ",\"url\":\"" + uniqueUrl() + "\"}"))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		long id = ((Number) JsonPath.read(created, "$.id")).longValue();
		mvc.perform(auth(patch("/sources/" + id)).content("{\"active\":false}")).andExpect(status().isOk())
				.andExpect(jsonPath("$.active").value(false));
		mvc.perform(auth(patch("/sources/" + id)).content("{\"active\":true}")).andExpect(status().isOk())
				.andExpect(jsonPath("$.active").value(true));
		mvc.perform(auth(patch("/sources/" + id)).content("{}")).andExpect(status().isBadRequest());
		mvc.perform(auth(patch("/sources/999999")).content("{\"active\":false}")).andExpect(status().isNotFound());
	}

	@Test
	void missingOrWrongApiKeyReturns401() throws Exception {
		mvc.perform(get("/institutions")).andExpect(status().isUnauthorized());
		mvc.perform(get("/sources").header("X-API-Key", "wrong")).andExpect(status().isUnauthorized());
		mvc.perform(post("/institutions").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void healthPathTraversalDoesNotBypassKey() throws Exception {
		mvc.perform(get("/actuator/health/../../institutions")).andExpect(status().isUnauthorized());
		mvc.perform(get("/actuator/health/")).andExpect(status().isUnauthorized());
		mvc.perform(get("/actuator/health;x=1")).andExpect(status().isUnauthorized());
	}

	@Test
	void institutionNameIsCaseInsensitiveUnique() throws Exception {
		String name = "Case " + UUID.randomUUID();
		createInstitution(name);
		mvc.perform(auth(post("/institutions")).content("{\"name\":\"" + name.toUpperCase() + "\"}"))
				.andExpect(status().isConflict());
	}

	@Test
	void urlWithCredentialsRejectedAndCaseNormalized() throws Exception {
		long inst = createInstitution("Norm " + UUID.randomUUID());
		mvc.perform(auth(post("/sources")).content(
				"{\"institutionId\":" + inst + ",\"url\":\"https://user:pw@example.com/a\"}"))
				.andExpect(status().isBadRequest());
		String path = UUID.randomUUID().toString();
		mvc.perform(auth(post("/sources")).content(
				"{\"institutionId\":" + inst + ",\"url\":\"HTTPS://Example.COM/" + path + "\"}"))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.url").value("https://example.com/" + path));
		mvc.perform(auth(post("/sources")).content(
				"{\"institutionId\":" + inst + ",\"url\":\"https://example.com/" + path + "\"}"))
				.andExpect(status().isConflict());
	}

	@Test
	void getSourceByIdAndLocationResolves() throws Exception {
		long inst = createInstitution("GetSrc " + UUID.randomUUID());
		String url = uniqueUrl();
		var created = mvc.perform(auth(post("/sources"))
				.content("{\"institutionId\":" + inst + ",\"url\":\"" + url + "\"}"))
				.andExpect(status().isCreated()).andReturn().getResponse();
		String location = created.getHeader("Location");
		mvc.perform(auth(get(location))).andExpect(status().isOk())
				.andExpect(jsonPath("$.url").value(url))
				.andExpect(jsonPath("$.institutionId").value(inst));
		mvc.perform(get(location)).andExpect(status().isUnauthorized());
	}

	@Test
	void fragmentIsStrippedSoVariantsConflict() throws Exception {
		long inst = createInstitution("Frag " + UUID.randomUUID());
		String url = uniqueUrl();
		mvc.perform(auth(post("/sources")).content(
				"{\"institutionId\":" + inst + ",\"url\":\"" + url + "#1\"}"))
				.andExpect(status().isCreated()).andExpect(jsonPath("$.url").value(url));
		mvc.perform(auth(post("/sources")).content(
				"{\"institutionId\":" + inst + ",\"url\":\"" + url + "#2\"}"))
				.andExpect(status().isConflict());
	}

	@Test
	void getUnknownSourceReturns404() throws Exception {
		mvc.perform(auth(get("/sources/999999"))).andExpect(status().isNotFound());
	}

	@Test
	void healthIsReachableWithoutKey() throws Exception {
		mvc.perform(get("/actuator/health")).andExpect(status().isOk());
	}

}
