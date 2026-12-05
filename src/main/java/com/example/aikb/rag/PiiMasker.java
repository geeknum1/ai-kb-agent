package com.example.aikb.rag;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 日志侧 PII 脱敏：手机号、身份证、银行卡、邮箱。
 * <p>
 * 只用于**落库的检索日志与审计明细**，不改写知识库原文、也不改写送进模型的资料——
 * 业务确实需要按手机号查客户时，脱敏原文会让检索失效；而日志是长期留存、最容易被拉出来分析的载体，
 * 必须默认脱敏。需要排障时按 docId/chunkId 回到原文，而不是靠在日志里看完整号码。
 * <p>
 * 可通过 {@code app.pii.mask-logs} 关闭（默认开启）。
 */
@Component
public class PiiMasker {

    private static final Pattern MOBILE = Pattern.compile("(?<!\\d)(1[3-9]\\d)(\\d{4})(\\d{4})(?!\\d)");
    private static final Pattern ID_CARD = Pattern.compile("(?<!\\d)(\\d{6})(\\d{8})(\\d{3}[\\dXx])(?!\\d)");
    private static final Pattern BANK_CARD = Pattern.compile("(?<!\\d)(\\d{12,15})(\\d{4})(?!\\d)");
    private static final Pattern EMAIL = Pattern.compile("([A-Za-z0-9._%+-]{1,2})[A-Za-z0-9._%+-]*(@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})");

    private final boolean enabled;

    public PiiMasker(@Value("${app.pii.mask-logs:true}") boolean enabled) {
        this.enabled = enabled;
    }

    public boolean enabled() {
        return enabled;
    }

    public String mask(String text) {
        if (!enabled || text == null || text.isEmpty()) {
            return text;
        }
        String masked = MOBILE.matcher(text).replaceAll("$1****$3");
        masked = ID_CARD.matcher(masked).replaceAll("$1********$3");
        masked = BANK_CARD.matcher(masked).replaceAll("****$2");
        Matcher email = EMAIL.matcher(masked);
        masked = email.replaceAll("$1***$2");
        return masked;
    }
}
