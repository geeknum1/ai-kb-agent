package com.example.aikb.rag;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PiiMaskerTest {

    private final PiiMasker masker = new PiiMasker(true);

    @Test
    void masksMobileNumber() {
        assertEquals("客户电话 138****8000，请回拨", masker.mask("客户电话 13800138000，请回拨"));
    }

    @Test
    void masksIdCard() {
        assertEquals("身份证 440106********1234", masker.mask("身份证 440106199001011234"));
    }

    @Test
    void masksBankCardKeepingLastFour() {
        assertEquals("卡号 ****7890", masker.mask("卡号 6222021234567890"));
    }

    @Test
    void masksEmailLocalPart() {
        assertTrue(masker.mask("联系 zhangsan@example.com").contains("zh***@example.com"));
    }

    @Test
    void keepsBusinessNumbers() {
        // 金额、条款号、错误码不是 PII，不能被吞掉
        String text = "一线城市住宿 600 元，错误码 40001，订单号 SO20261205001";
        assertEquals(text, masker.mask(text));
    }

    @Test
    void disabledMaskerReturnsOriginal() {
        PiiMasker disabled = new PiiMasker(false);
        assertFalse(disabled.enabled());
        assertEquals("13800138000", disabled.mask("13800138000"));
    }

    @Test
    void nullAndBlankAreSafe() {
        assertEquals(null, masker.mask(null));
        assertEquals("", masker.mask(""));
    }
}
