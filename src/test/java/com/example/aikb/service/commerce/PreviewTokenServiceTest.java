package com.example.aikb.service.commerce;

import com.example.aikb.common.BizException;
import com.example.aikb.config.AiServiceProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** 预览确认令牌只对"同一工具 + 同一入参 + 同一租户 + 同一操作人"有效。 */
class PreviewTokenServiceTest {

    private PreviewTokenService service() {
        AiServiceProperties props = new AiServiceProperties();
        props.setToken("test-token");
        // 单测不连 Redis：给一个空 BeanFactory，服务会自动退回进程内令牌缓存
        return new PreviewTokenService(props,
                new DefaultListableBeanFactory().getBeanProvider(StringRedisTemplate.class));
    }

    @Test
    void 正常签发与校验通过() {
        PreviewTokenService svc = service();
        String token = svc.issue("createReturnRequest", "SO1|质量问题|SKU x1|2|null", "east", "admin");
        assertDoesNotThrow(() -> svc.verify(token, "createReturnRequest", "SO1|质量问题|SKU x1|2|null", "east", "admin"));
    }

    @Test
    void 入参被篡改则拒绝() {
        PreviewTokenService svc = service();
        String token = svc.issue("createReturnRequest", "SO1|质量问题|SKU x1|2|null", "east", "admin");
        assertThrows(BizException.class,
                () -> svc.verify(token, "createReturnRequest", "SO1|质量问题|SKU x9|2|null", "east", "admin"));
    }

    @Test
    void 换人换租户都拒绝() {
        PreviewTokenService svc = service();
        String token = svc.issue("createApprovalTask", "SO1|599.00|质量问题", "east", "admin");
        assertThrows(BizException.class,
                () -> svc.verify(token, "createApprovalTask", "SO1|599.00|质量问题", "east", "other"));
        assertThrows(BizException.class,
                () -> svc.verify(token, "createApprovalTask", "SO1|599.00|质量问题", "west", "admin"));
    }

    @Test
    void 空令牌拒绝() {
        assertThrows(BizException.class,
                () -> service().verify(null, "createApprovalTask", "x", "east", "admin"));
    }
}