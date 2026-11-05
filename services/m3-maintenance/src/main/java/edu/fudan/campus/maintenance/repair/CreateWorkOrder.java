package edu.fudan.campus.maintenance.repair;

import edu.fudan.campus.common.exception.BusinessException;
import edu.fudan.campus.common.exception.CommonErrorCode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public record CreateWorkOrder(long roomId, String description, String clientRequestId) {
    public CreateWorkOrder {
        if (roomId <= 0 || description == null || clientRequestId == null) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST);
        }
        description = description.strip();
        if (description.isBlank() || description.codePointCount(0, description.length()) > 2000
                || !clientRequestId.matches("[A-Za-z0-9._:-]{1,64}")) {
            throw new BusinessException(CommonErrorCode.BAD_REQUEST);
        }
    }

    /** A versioned, unambiguous representation: numeric room ID, then the exact stripped text. */
    public String requestHash() {
        try {
            byte[] bytes = ("v1\n" + roomId + "\n" + description).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by Java", e);
        }
    }
}
