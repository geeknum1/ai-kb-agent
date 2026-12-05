package com.example.aikb.service;

import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Prompt 模板渲染：把 {{变量}} 替换为内置变量或应用自定义变量。
 * 未定义的变量保留原样，保存时由调用方做校验。
 */
@Component
public class PromptTemplateRenderer {

    public static final Set<String> BUILTIN_VARIABLES =
            Set.of("question", "app_name", "tenant", "user", "current_date");

    private static final Pattern PATTERN = Pattern.compile("\\{\\{\\s*([A-Za-z_][A-Za-z0-9_]*)\\s*}}");

    public String render(String template, Map<String, String> variables, Map<String, String> builtins) {
        if (template == null || template.isBlank()) {
            return template;
        }
        Matcher matcher = PATTERN.matcher(template);
        StringBuilder result = new StringBuilder(template.length());
        while (matcher.find()) {
            String key = matcher.group(1);
            String value = builtins == null ? null : builtins.get(key);
            if (value == null && variables != null) {
                value = variables.get(key);
            }
            matcher.appendReplacement(result,
                    Matcher.quoteReplacement(value == null ? matcher.group(0) : value));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    public Set<String> unknownVariables(String template, Set<String> customKeys) {
        if (template == null || template.isBlank()) {
            return Set.of();
        }
        Set<String> unknown = new LinkedHashSet<>();
        Matcher matcher = PATTERN.matcher(template);
        while (matcher.find()) {
            String key = matcher.group(1);
            boolean builtin = BUILTIN_VARIABLES.contains(key);
            boolean custom = customKeys != null && customKeys.contains(key);
            if (!builtin && !custom) {
                unknown.add(key);
            }
        }
        return unknown;
    }
}
