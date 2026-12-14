package de.kreiscraft.testsupport;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SchemaValidatorsConfig;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.yaml.snakeyaml.Yaml;

/**
 * Validates JSON bodies against the component schemas of the published OpenAPI document
 * ({@code docs-site/public/reference/openapi.yaml}), the contract between plugin and website.
 */
public final class OpenApiContract {

    private static final Path DOCUMENT = Path.of("docs-site/public/reference/openapi.yaml");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final JsonNode COMPONENTS = loadComponents();

    private OpenApiContract() {}

    /** Returns the violations of {@code json} against {@code #/components/schemas/<schema>}. */
    public static List<String> violations(String schema, String json) {
        try {
            return validator(schema).validate(MAPPER.readTree(json)).stream()
                    .map(ValidationMessage::getMessage).sorted().toList();
        } catch (IOException e) {
            throw new IllegalArgumentException("not JSON: " + json, e);
        }
    }

    /** Returns the violations of {@code json} against an array of {@code itemSchema}. */
    public static List<String> arrayViolations(String itemSchema, String json) {
        Map<String, Object> root = Map.of("type", "array", "items",
                Map.of("$ref", "#/components/schemas/" + itemSchema), "components", MAPPER.convertValue(COMPONENTS,
                        Map.class));
        try {
            return schemaOf(MAPPER.valueToTree(root)).validate(MAPPER.readTree(json)).stream()
                    .map(ValidationMessage::getMessage).sorted().toList();
        } catch (IOException e) {
            throw new IllegalArgumentException("not JSON: " + json, e);
        }
    }

    private static JsonSchema validator(String schema) {
        Map<String, Object> root = Map.of("$ref", "#/components/schemas/" + schema, "components",
                MAPPER.convertValue(COMPONENTS, Map.class));
        return schemaOf(MAPPER.valueToTree(root));
    }

    private static JsonSchema schemaOf(JsonNode root) {
        SchemaValidatorsConfig config = SchemaValidatorsConfig.builder().formatAssertionsEnabled(true).build();
        return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(root, config);
    }

    private static JsonNode loadComponents() {
        try (Reader reader = Files.newBufferedReader(DOCUMENT)) {
            Map<String, Object> document = new Yaml().load(reader);
            return MAPPER.valueToTree(document.get("components"));
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + DOCUMENT, e);
        }
    }
}
