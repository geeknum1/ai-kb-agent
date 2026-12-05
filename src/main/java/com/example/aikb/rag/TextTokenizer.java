package com.example.aikb.rag;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 轻量分词：中文按单字 + 相邻双字，英文/数字按连续串。
 * 同时用于哈希向量与本地重排，保证两处语义口径一致。
 */
public final class TextTokenizer {

    private TextTokenizer() {
    }

    public static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return tokens;
        }
        String content = text.toLowerCase();
        StringBuilder word = new StringBuilder();
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (isCjk(c)) {
                flush(tokens, word);
                tokens.add(String.valueOf(c));
                if (i + 1 < content.length() && isCjk(content.charAt(i + 1))) {
                    tokens.add(content.substring(i, i + 2));
                }
            } else if (Character.isLetterOrDigit(c)) {
                word.append(c);
            } else {
                flush(tokens, word);
            }
        }
        flush(tokens, word);
        return tokens;
    }

    public static List<String> distinctTokens(String text) {
        Set<String> unique = new LinkedHashSet<>(tokenize(text));
        return new ArrayList<>(unique);
    }

    private static void flush(List<String> tokens, StringBuilder word) {
        if (word.length() > 0) {
            tokens.add(word.toString());
            word.setLength(0);
        }
    }

    private static boolean isCjk(char c) {
        return c >= 0x4E00 && c <= 0x9FFF;
    }
}
