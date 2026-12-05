package com.example.aikb.agent;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PreviewTokenServiceTest {

    private final PreviewTokenService service = new PreviewTokenService();

    @Test
    void tokenIsSingleUse() {
        String token = service.issue("createReturnRequest", "SO1|NO_REASON|1|0");
        assertTrue(service.consume(token, "createReturnRequest", "SO1|NO_REASON|1|0"));
        assertFalse(service.consume(token, "createReturnRequest", "SO1|NO_REASON|1|0"),
                "凭证只能消费一次，防止重复建单");
    }

    @Test
    void tokenRejectsChangedArguments() {
        String token = service.issue("createReturnRequest", "SO1|NO_REASON|1|0");
        assertFalse(service.consume(token, "createReturnRequest", "SO1|NO_REASON|5|0"),
                "参数与预览不一致时必须拒绝执行");
        assertFalse(service.consume(token, "createApprovalTask", "SO1|NO_REASON|1|0"),
                "凭证不能跨工具复用");
    }

    @Test
    void missingTokenIsRejected() {
        assertFalse(service.consume("", "createReturnRequest", "SO1|NO_REASON|1|0"));
        assertFalse(service.consume(null, "createReturnRequest", "SO1|NO_REASON|1|0"));
        assertFalse(service.consume("not-exists", "createReturnRequest", "SO1|NO_REASON|1|0"));
    }
}
