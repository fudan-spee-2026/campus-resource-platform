package edu.fudan.campus.classroom.integration;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.TreeMap;

/** Bounded business payload canonicalization. Errors deliberately omit input and parser causes. */
final class OutboxPayload {
    private final ObjectMapper json;
    private final ObjectReader reader;

    OutboxPayload(ObjectMapper mapper) {
        json = mapper.copy();
        reader = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    }

    Encoded encode(OutboxStore.Command command) {
        if (command == null || command.applicationId() <= 0 || command.aggregateVersion() < 0
                || command.eventType() == null || !command.eventType().matches("[A-Z][A-Z0-9_]{0,63}")
                || command.commandId() == null || !command.commandId().matches("[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}")
                || command.payloadJson() == null
                || !StandardCharsets.UTF_8.newEncoder().canEncode(command.payloadJson())
                || command.payloadJson().getBytes(StandardCharsets.UTF_8).length > 65536) {
            throw invalid();
        }
        try {
            JsonNode payload = reader.readTree(command.payloadJson());
            if (payload == null || !payload.isObject()) {
                throw invalid();
            }
            payload = sorted(payload, 0);
            String canonical = json.writeValueAsString(payload);
            ObjectNode envelope = JsonNodeFactory.instance.objectNode();
            envelope.put("applicationId", command.applicationId());
            envelope.put("eventType", command.eventType());
            envelope.put("aggregateVersion", command.aggregateVersion());
            envelope.set("payload", payload);
            return new Encoded(canonical, MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(envelope)));
        } catch (JsonProcessingException malformed) {
            throw invalid();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable");
        }
    }

    private JsonNode sorted(JsonNode node, int depth) {
        if (depth > 40) {
            throw invalid();
        }
        if (node.isObject()) {
            TreeMap<String, JsonNode> fields = new TreeMap<>();
            node.fields().forEachRemaining(entry -> {
                if (!StandardCharsets.UTF_8.newEncoder().canEncode(entry.getKey())) throw invalid();
                fields.put(entry.getKey(), entry.getValue());
            });
            ObjectNode result = JsonNodeFactory.instance.objectNode();
            fields.forEach((key, value) -> result.set(key, sorted(value, depth + 1)));
            return result;
        }
        if (node.isArray()) {
            var result = JsonNodeFactory.instance.arrayNode();
            node.forEach(value -> result.add(sorted(value, depth + 1)));
            return result;
        }
        if (node.isTextual() && !StandardCharsets.UTF_8.newEncoder().canEncode(node.textValue())) {
            throw invalid();
        }
        return node;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid outbox command or business payload");
    }

    record Encoded(String json, byte[] hash) { }
}
