package com.example.aikb.agent;

import java.util.regex.Pattern;

/**
 * 敏感信息脱敏：手机号、身份证号在进入模型上下文与调用日志前统一打码。
 */
public final class MaskingUtil {

    private static final Pattern PHONE = Pattern.compile("(?<!\\d)(1[3-9]\\d{9})(?!\\d)");
    private static final Pattern ID_CARD = Pattern.compile("(?<!\\d)(\\d{6})\\d{8}(\\d{3}[\\dXx])(?!\\d)");

    private MaskingUtil() {
    }

    public static String mask(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        String masked = PHONE.matcher(text).replaceAll(match ->
                match.group(1).substring(0, 3) + "****" + match.group(1).substring(7));
        masked = ID_CARD.matcher(masked).replaceAll(match ->
                match.group(1) + "********" + match.group(2));
        return masked;
    }
}
