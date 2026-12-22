package com.wesley.web_scraper.spike;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.ObjectMappers;
import com.anthropic.models.messages.JsonOutputFormat;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

// spike: compat test, revisit
class StackCompatibilitySpikeTest {

    enum Degree { BACHELOR, MASTER, DOCTORATE, TECHNICAL }

    record Extraction(String title, Degree degree, Double tuitionFee, String startDate, Integer durationMonths) {}

    static final String VALID = """
            {"title":"Computer Science","degree":null,"tuitionFee":null,"startDate":"2026-09-01","durationMonths":null}""";

    private final JsonMapper mapper = JsonMapper.builder().build();

    private String schemaText() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/spike/course-extraction.schema.json")) {
            return new String(in.readAllBytes());
        }
    }

    private Schema localSchema() throws Exception {
        return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(schemaText(), InputFormat.JSON);
    }

    /** API schema = local schema without minimum/maximum. */
    private Map<String, Object> apiSchema() throws Exception {
        JsonNode root = mapper.readTree(schemaText());
        stripNumericConstraints(root);
        @SuppressWarnings("unchecked")
        Map<String, Object> m = mapper.treeToValue(root, Map.class);
        m.remove("$schema");
        return m;
    }

    private void stripNumericConstraints(JsonNode n) {
        if (n.isObject()) {
            ((tools.jackson.databind.node.ObjectNode) n).remove(List.of("minimum", "maximum"));
            n.forEach(this::stripNumericConstraints);
        }
    }

    private MessageCreateParams params(String text) throws Exception {
        JsonOutputFormat.Schema.Builder sb = JsonOutputFormat.Schema.builder();
        apiSchema().forEach((k, v) -> sb.putAdditionalProperty(k, JsonValue.from(v)));
        return MessageCreateParams.builder()
                .model("claude-haiku-5-5")
                .maxTokens(512)
                .outputConfig(OutputConfig.builder()
                        .format(JsonOutputFormat.builder().schema(sb.build()).build())
                        .build())
                .addUserMessage(text)
                .build();
    }

    @Test
    void jackson3_parsesExtractionWithNulls() throws Exception {
        Extraction e = mapper.readValue("""
                {"title":"MSc AI","degree":"MASTER","tuitionFee":null,"startDate":null,"durationMonths":null}""",
                Extraction.class);
        assertEquals(Degree.MASTER, e.degree());
        assertNull(e.tuitionFee());
        assertNull(e.startDate());
        assertNull(e.durationMonths());
        Extraction e2 = mapper.readValue(VALID, Extraction.class);
        assertNull(e2.degree());
    }

    @Test
    void schemaValidator_acceptsNullsRejectsMissingAndExtra() throws Exception {
        Schema s = localSchema();
        assertTrue(s.validate(VALID, InputFormat.JSON).isEmpty());
        assertFalse(s.validate("""
                {"title":"x","degree":null,"tuitionFee":null,"startDate":null}""", InputFormat.JSON).isEmpty());
        assertFalse(s.validate("""
                {"title":"x","degree":null,"tuitionFee":null,"startDate":null,"durationMonths":null,"extra":1}""",
                InputFormat.JSON).isEmpty());
        assertFalse(s.validate("""
                {"title":"x","degree":"PHD","tuitionFee":null,"startDate":null,"durationMonths":null}""",
                InputFormat.JSON).isEmpty());
        List<Error> neg = s.validate("""
                {"title":"x","degree":null,"tuitionFee":-1,"startDate":null,"durationMonths":null}""", InputFormat.JSON);
        assertFalse(neg.isEmpty());
    }

    @Test
    void anthropicSdk_buildsStructuredOutputRequestWithNullableSchema() throws Exception {
        MessageCreateParams p = params("hello");
        com.fasterxml.jackson.databind.json.JsonMapper m2 = ObjectMappers.jsonMapper();
        String body = m2.writeValueAsString(p._body());
        System.out.println("REQUEST BODY: " + body);
        com.fasterxml.jackson.databind.JsonNode root = m2.readTree(body);
        assertEquals("claude-haiku-5-5", root.get("model").asText());
        com.fasterxml.jackson.databind.JsonNode schema = root.at("/output_config/format/schema");
        assertFalse(schema.isMissingNode(), body);
        assertEquals("[\"string\",\"null\"]", schema.at("/properties/title/type").toString());
        assertEquals("[\"number\",\"null\"]", schema.at("/properties/tuitionFee/type").toString());
        assertEquals(false, schema.get("additionalProperties").asBoolean(true));
        assertFalse(schema.toString().contains("minimum"));
        assertFalse(schema.toString().contains("maximum"));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "ANTHROPIC_API_KEY", matches = ".+")
    void liveHaiku_acceptsNullableSchema() throws Exception {
        AnthropicClient client = AnthropicOkHttpClient.fromEnv();
        Message msg = client.messages().create(params(
                "Extract course data from this page text. Use null for anything not stated.\n\n"
                        + "Page: Welcome to the Master in Data Science program. Apply now!"));
        System.out.println("USAGE: in=" + msg.usage().inputTokens() + " out=" + msg.usage().outputTokens());
        String json = msg.content().stream().filter(b -> b.isText()).map(b -> b.asText().text()).findFirst().orElseThrow();
        System.out.println("RESPONSE: " + json);
        Extraction e = mapper.readValue(json, Extraction.class);
        assertTrue(localSchema().validate(json, InputFormat.JSON).isEmpty());
        assertEquals(Degree.MASTER, e.degree());
        assertNull(e.tuitionFee());
        assertNull(e.startDate());
        assertNull(e.durationMonths());
    }

    @Test
    void bothJacksonVersionsCoexist() throws Exception {
        JsonNode n3 = mapper.readTree("{\"a\":null}");
        com.fasterxml.jackson.databind.JsonNode n2 =
                new com.fasterxml.jackson.databind.ObjectMapper().readTree("{\"a\":null}");
        assertTrue(n3.get("a").isNull());
        assertTrue(n2.get("a").isNull());
        System.out.println("J3=" + tools.jackson.core.json.PackageVersion.VERSION
                + " J2=" + com.fasterxml.jackson.core.json.PackageVersion.VERSION);
    }
}
