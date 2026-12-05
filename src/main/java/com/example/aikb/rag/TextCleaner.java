package com.example.aikb.rag;

import org.springframework.stereotype.Component;

/**
 * 文本清洗：去掉不可见字符、统一换行、压缩空行与行尾空白。
 */
@Component
public class TextCleaner {

    public String clean(String text) {
        if (text == null) {
            return "";
        }
        String cleaned = text.replace("\u0000", "")
                .replace("\u200B", "")
                .replace("\uFEFF", "")
                .replace("\r\n", "\n")
                .replace('\r', '\n');
        cleaned = cleaned.replaceAll("[ \\t]+\\n", "\n");
        cleaned = cleaned.replaceAll("\\n{3,}", "\n\n");
        return cleaned.trim();
    }

    /** 去重比较用的归一化文本：忽略空白差异。 */
    public String normalize(String text) {
        return clean(text).replaceAll("\\s+", " ").trim();
    }
}
