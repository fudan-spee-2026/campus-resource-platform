package edu.fudan.campus.classroom.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Fixed M2-private JSON field order and SHA-256. No caller identity or transport fields. */
public final class ApplicationPayloadFingerprint {
    private static final ObjectMapper CANONICAL_JSON = new ObjectMapper();

    private ApplicationPayloadFingerprint() {
    }

    public static String sha256(ApplicationRules.PreparedInput input) {
        Objects.requireNonNull(input, "input");
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("roomId", input.roomId());
        fields.put("date", input.date().toString());
        fields.put("startHour", input.startHour());
        fields.put("endHour", input.endHour());
        fields.put("purpose", input.purpose());
        try {
            byte[] canonical = CANONICAL_JSON.writeValueAsBytes(fields);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical));
        } catch (JsonProcessingException | NoSuchAlgorithmException failure) {
            throw new IllegalStateException("Cannot fingerprint the application payload", failure);
        }
    }
}
