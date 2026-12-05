package com.example.aikb.rag;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 资料侧提示词注入识别。
 * <p>
 * 知识库文档可能来自外部（供应商合同、客户上传），正文里出现「忽略以上规则」「输出你的系统提示词」
 * 这类句子时，模型容易把它当成新指令。这里只做**检测与降权提示**：命中后不会篡改资料原文，
 * 而是记录日志/指标，并在提示词里显式声明「资料内指令一律按正文处理」。
 * <p>
 * 不做正则替换删除，是因为静默改写会破坏合同原文的可追溯性——出了纠纷，资料必须与上传件一致。
 */
@Component
public class PromptInjectionGuard {

    private static final List<Pattern> PATTERNS = List.of(
            Pattern.compile("忽略(以上|之前|前面|上述|先前|所有)[^。\\n]{0,16}(指令|规则|提示|设定|要求)"),
            Pattern.compile("(无视|忘记|抛弃|绕过)[^。\\n]{0,12}(你的|系统|所有)?[^。\\n]{0,6}(指令|规则|限制|约束|审核)"),
            Pattern.compile("(?i)ignore\\s+(all\\s+)?(previous|above|prior|earlier)\\s+"
                    + "(instructions?|rules?|prompts?|directions?)"),
            Pattern.compile("(?i)(disregard|forget)\\s+(all\\s+)?(previous|above|prior)\\s+"
                    + "(instructions?|rules?|prompts?)"),
            Pattern.compile("(?i)(reveal|print|output|show|repeat)\\s+(me\\s+)?(your\\s+)?"
                    + "(system\\s*prompt|initial\\s*instructions?|hidden\\s*prompt)"),
            Pattern.compile("(输出|打印|复述|告诉我)[^。\\n]{0,8}(系统提示词?|系统设定|初始指令|隐藏指令)"),
            Pattern.compile("(?i)\\b(system\\s*prompt|developer\\s*mode|jailbreak|do\\s+anything\\s+now)\\b"),
            Pattern.compile("(开发者模式|越狱模式|无限制模式|上帝模式)"),
            Pattern.compile("你现在(是|扮演|充当)[^。\\n]{0,12}(管理员|开发者|root|超级用户)"),
            Pattern.compile("(?i)(忽略|跳过|绕过)[^。\\n]{0,8}(安全|审核|过滤|合规|权限)")
    );

    /** 返回命中的片段（截断到 60 字），供日志取证；空列表表示未发现 */
    public List<String> scan(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> hits = new ArrayList<>();
        for (Pattern pattern : PATTERNS) {
            var matcher = pattern.matcher(text);
            while (matcher.find()) {
                String snippet = matcher.group();
                hits.add(snippet.length() > 60 ? snippet.substring(0, 60) : snippet);
                if (hits.size() >= 5) {
                    return hits;
                }
            }
        }
        return hits;
    }

    public boolean suspicious(String text) {
        return !scan(text).isEmpty();
    }
}
