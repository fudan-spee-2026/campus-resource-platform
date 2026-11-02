package edu.fudan.campus.classroom.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * S1 contract-document checks only. These do not prove HTTP implementation,
 * authentication, MySQL behavior or agreement by another module's owners.
 */
class ContractSnapshotTest {

    private static final Set<String> METHODS =
            Set.of("get", "post", "put", "patch", "delete", "head", "options", "trace");
    private static final Map<String, JsonNode> SNAPSHOTS = new LinkedHashMap<>();

    @BeforeAll
    static void readSnapshots() throws IOException {
        Path root = Path.of("").toAbsolutePath();
        while (root != null && !Files.exists(root.resolve("docs/api/snapshots/m2-openapi.json"))) {
            root = root.getParent();
        }
        assertNotNull(root, "Run from the repository; contract snapshots must be available");
        ObjectMapper mapper = new ObjectMapper();
        for (String service : new String[]{"m1", "m2", "m3"}) {
            SNAPSHOTS.put(service, mapper.readTree(root.resolve(
                    "docs/api/snapshots/" + service + "-openapi.json").toFile()));
        }
    }

    @Test
    void snapshotsDeclareTheirScopeAndDoNotClaimUnreviewedContractsAreLive() {
        SNAPSHOTS.forEach((service, root) -> {
            assertEquals("3.0.3", root.path("openapi").asText(), service);
            assertFalse(root.path("info").path("version").asText().isBlank(), service);
            assertFalse(root.path("x-contract-scope").asText().isBlank(), service);
            if ("DRAFT_UNREVIEWED".equals(root.path("x-review-status").asText())) {
                assertTrue(root.path("info").path("title").asText().contains("NOT REVIEWED"), service);
            }
        });
        assertTrue(SNAPSHOTS.get("m1").path("x-contract-scope").asText().contains("PARTIAL"));
        assertTrue(SNAPSHOTS.get("m3").path("x-contract-scope").asText().contains("PARTIAL"));
    }

    @Test
    void everyLocalReferenceResolvesAndRequiredFieldsAreDeclared() {
        SNAPSHOTS.forEach((service, root) -> walk(root, node -> {
            if (node.has("$ref")) {
                String reference = node.path("$ref").asText();
                assertTrue(reference.startsWith("#/"), service + ": " + reference);
                assertFalse(root.at(reference.substring(1)).isMissingNode(), service + ": " + reference);
            }
            if (node.has("properties") && node.has("required")) {
                assertTrue(node.path("required").isArray(), service);
                Set<String> names = new HashSet<>();
                node.path("required").forEach(name -> {
                    assertTrue(names.add(name.asText()), "duplicate required field: " + name);
                    assertTrue(node.path("properties").has(name.asText()), "undeclared required field: " + name);
                });
            }
        }));
    }

    @Test
    void operationsHaveUniqueIdsBoundPathParametersAndRealErrorStatuses() {
        SNAPSHOTS.forEach((service, root) -> {
            Set<String> operationIds = new HashSet<>();
            root.path("paths").fields().forEachRemaining(path -> {
                path.getValue().fields().forEachRemaining(method -> {
                    if (!METHODS.contains(method.getKey())) {
                        return;
                    }
                    JsonNode operation = method.getValue();
                    String id = operation.path("operationId").asText();
                    assertFalse(id.isBlank(), path.getKey());
                    assertTrue(operationIds.add(id), "duplicate operationId: " + id);
                    for (String status : Set.of("400", "401", "403", "404", "409", "500", "503")) {
                        assertTrue(operation.path("responses").has(status), service + ": " + id + ": " + status);
                    }
                    Set<String> bound = new HashSet<>();
                    operation.path("parameters").forEach(parameter -> {
                        if ("path".equals(parameter.path("in").asText())) {
                            assertTrue(parameter.path("required").asBoolean());
                            bound.add("{" + parameter.path("name").asText() + "}");
                        }
                    });
                    java.util.regex.Matcher matcher =
                            java.util.regex.Pattern.compile("\\{[^}]+}").matcher(path.getKey());
                    while (matcher.find()) {
                        assertTrue(bound.contains(matcher.group()), id + ": " + matcher.group());
                    }
                });
            });
        });
    }

    @Test
    void applicationCreationRequiresIdempotencyAndRejectsServerOwnedFields() {
        JsonNode root = SNAPSHOTS.get("m2");
        JsonNode operation = operation(root, "/applications", "post");
        boolean hasKey = false;
        for (JsonNode parameter : operation.path("parameters")) {
            if ("Idempotency-Key".equals(parameter.path("name").asText())) {
                assertEquals("header", parameter.path("in").asText());
                assertTrue(parameter.path("required").asBoolean());
                assertEquals(1, parameter.path("schema").path("minLength").asInt());
                hasKey = true;
            }
        }
        assertTrue(hasKey);
        JsonNode schema = requestSchema(root, operation);
        assertFalse(schema.path("additionalProperties").asBoolean(true));
        for (String serverField : Set.of("applicantId", "departmentCode", "status", "expiresAt")) {
            assertFalse(schema.path("properties").has(serverField), serverField);
        }
        assertEquals(24, schema.path("properties").path("endHour").path("maximum").asInt());
    }

    @Test
    void pendingActionsRequireOptimisticVersionAndKeepTheStateVocabularyStable() {
        JsonNode root = SNAPSHOTS.get("m2");
        for (String action : Set.of("approve", "reject", "cancel")) {
            JsonNode schema = requestSchema(root, operation(root, "/applications/{id}/" + action, "post"));
            assertTrue(strings(schema.path("required")).contains("expectedVersion"), action);
            assertFalse(schema.path("properties").has("stage"), "Client must not choose a stage");
        }
        assertEquals(Set.of("PENDING_L1", "PENDING_L2", "CONFIRMING", "APPROVED",
                        "REJECTED", "EXPIRED", "CANCELLED", "CONFLICT"),
                strings(root.at("/components/schemas/ApplicationStatus/enum")));
        JsonNode rejection = requestSchema(root, operation(root, "/applications/{id}/reject", "post"));
        assertTrue(strings(rejection.path("required")).contains("comment"));
        assertEquals(1, rejection.path("properties").path("comment").path("minLength").asInt());
    }

    @Test
    void roomCommandsSeparateOwnershipDeduplicationAndCancellationVersion() {
        JsonNode root = SNAPSHOTS.get("m1");
        for (String command : Set.of("BlockCommand", "ReleaseCommand")) {
            JsonNode schema = root.at("/components/schemas/" + command);
            assertTrue(strings(schema.path("required")).containsAll(
                    Set.of("roomId", "date", "hourSlots", "allocationRef", "refId", "desiredVersion")));
            assertTrue(schema.path("properties").path("hourSlots").path("uniqueItems").asBoolean());
            assertEquals(23, schema.path("properties").path("hourSlots").path("items").path("maximum").asInt());
        }
        assertTrue(strings(root.at("/components/schemas/BlockCommand/required")).contains("validBefore"));
        assertFalse(strings(root.at("/components/schemas/ReleaseCommand/required")).contains("validBefore"));
        assertTrue(root.path("paths").has("/integration/rooms/allocations/{allocationRef}"));
        assertTrue(strings(root.at("/components/schemas/RoomCommandResult/required"))
                .containsAll(Set.of("effectiveVersion", "occupancyStatus", "allocationRef", "refId")));
    }

    @Test
    void integrationWritesRequireServiceKindAudienceSubjectAndSpecificPermission() {
        JsonNode m1Operation = operation(SNAPSHOTS.get("m1"), "/integration/rooms/block", "post");
        JsonNode m3Operation = operation(SNAPSHOTS.get("m3"), "/integration/notifications", "post");
        for (JsonNode operation : new JsonNode[]{m1Operation, m3Operation}) {
            assertEquals("SERVICE", operation.path("x-caller-kind").asText());
            assertEquals("m2-classroom", operation.path("x-required-subject").asText());
        }
        assertEquals("campus-m1", m1Operation.path("x-required-audience").asText());
        assertEquals("campus-m3", m3Operation.path("x-required-audience").asText());
        assertEquals(Set.of("integration:rooms:block"), strings(m1Operation.path("x-required-permissions")));
        assertEquals(Set.of("integration:notifications:send"), strings(m3Operation.path("x-required-permissions")));
        assertEquals("USER", operation(SNAPSHOTS.get("m2"), "/applications", "post").path("x-caller-kind").asText());
        JsonNode loginSecurity = operation(SNAPSHOTS.get("m2"), "/auth/login", "post").path("security");
        assertTrue(loginSecurity.isArray());
        assertTrue(loginSecurity.isEmpty());
    }

    @Test
    void notificationContractCarriesDurableDeduplicationAndExplicitRecipients() {
        JsonNode root = SNAPSHOTS.get("m3");
        JsonNode schema = requestSchema(root, operation(root, "/integration/notifications", "post"));
        assertTrue(strings(schema.path("required")).containsAll(
                Set.of("eventId", "applicationId", "occurredAt", "templateCode", "recipients", "parameters")));
        assertEquals(1, schema.path("properties").path("recipients").path("minItems").asInt());
        assertTrue(strings(root.at("/components/schemas/NotificationRecipient/required"))
                .containsAll(Set.of("userId", "email")));
        assertEquals(Set.of("ACCEPTED", "ALREADY_ACCEPTED"),
                strings(root.at("/components/schemas/NotificationReceipt/properties/result/enum")));
    }

    private static JsonNode operation(JsonNode root, String path, String method) {
        JsonNode operation = root.path("paths").path(path).path(method);
        assertFalse(operation.isMissingNode(), method + " " + path);
        return operation;
    }

    private static JsonNode requestSchema(JsonNode root, JsonNode operation) {
        JsonNode reference = operation.at("/requestBody/content/application~1json/schema/$ref");
        assertTrue(reference.isTextual(), "Request body must reference a named schema");
        JsonNode schema = root.at(reference.asText().substring(1));
        assertFalse(schema.isMissingNode());
        return schema;
    }

    private static Set<String> strings(JsonNode node) {
        Set<String> values = new HashSet<>();
        node.forEach(value -> values.add(value.asText()));
        return values;
    }

    private static void walk(JsonNode node, Consumer<JsonNode> visit) {
        visit.accept(node);
        if (node.isContainerNode()) {
            node.forEach(child -> walk(child, visit));
        }
    }
}
