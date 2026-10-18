package edu.fudan.campus.common.response;

import edu.fudan.campus.common.exception.CommonErrorCode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ApiResponseTest {

    @Test
    void okWrapsDataWithSuccessCode() {
        ApiResponse<List<String>> resp = ApiResponse.ok(List.of("a", "b"));

        assertEquals(ApiResponse.SUCCESS_CODE, resp.getCode());
        assertEquals("ok", resp.getMessage());
        assertEquals(List.of("a", "b"), resp.getData());
    }

    @Test
    void okWithoutDataHasNullData() {
        ApiResponse<Void> resp = ApiResponse.ok();

        assertEquals(0, resp.getCode());
        assertNull(resp.getData());
    }

    @Test
    void failCarriesErrorCodeAndMessage() {
        ApiResponse<Void> resp = ApiResponse.fail(CommonErrorCode.CONFLICT);

        assertEquals(40900, resp.getCode());
        assertEquals(CommonErrorCode.CONFLICT.getMessage(), resp.getMessage());
        assertNull(resp.getData());
    }

    @Test
    void failCanOverrideMessage() {
        ApiResponse<Void> resp = ApiResponse.fail(CommonErrorCode.CONFLICT, "该时段已被占用");

        assertEquals(40900, resp.getCode());
        assertEquals("该时段已被占用", resp.getMessage());
    }
}
