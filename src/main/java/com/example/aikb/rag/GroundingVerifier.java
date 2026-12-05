package com.example.aikb.rag;

import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 引用校验：企业知识库的回答必须「可溯源」——每个结论都要能指回资料块，且编号必须在资料范围内。
 * <p>
 * 这里只判断引用结构是否成立（有没有引用、编号是否越界），不判断内容是否真的被资料支持，
 * 后者需要模型评审或人工抽检，不能靠正则冒充。
 * <p>
 * 支持的写法：【来源：1】、【来源：1、2】、【来源:1,2】、【来源：1 2】。
 */
@Component
public class GroundingVerifier {

    /** 【来源：1】/【来源:1、2】等；编号部分允许逗号、顿号、空格分隔 */
    private static final Pattern CITATION = Pattern.compile(
            "【\\s*来源\\s*[：:]\\s*([0-9,，、\\s]+?)\\s*】");

    /** 模型偶尔用半角括号或 [来源:1]，一并识别 */
    private static final Pattern CITATION_ALT = Pattern.compile(
            "[\\[（(]\\s*来源\\s*[：:]\\s*([0-9,，、\\s]+?)\\s*[\\]）)]");

    public record Result(boolean grounded, int citations, int distinctSources, int invalid) {
        public static Result refused() {
            return new Result(true, 0, 0, 0);
        }
    }

    /**
     * @param answer      模型输出
     * @param sourceCount 本次送入提示词的资料块数量
     */
    public Result verify(String answer, int sourceCount) {
        if (answer == null || answer.isBlank()) {
            return new Result(false, 0, 0, 0);
        }
        Set<Integer> distinct = new LinkedHashSet<>();
        int citations = 0;
        int invalid = 0;
        for (Pattern pattern : new Pattern[]{CITATION, CITATION_ALT}) {
            Matcher matcher = pattern.matcher(answer);
            while (matcher.find()) {
                for (String part : matcher.group(1).split("[,，、\\s]+")) {
                    if (part.isBlank()) {
                        continue;
                    }
                    citations++;
                    try {
                        int number = Integer.parseInt(part.trim());
                        if (number >= 1 && number <= sourceCount) {
                            distinct.add(number);
                        } else {
                            invalid++;
                        }
                    } catch (NumberFormatException e) {
                        invalid++;
                    }
                }
            }
        }
        boolean grounded = invalid == 0 && !distinct.isEmpty();
        return new Result(grounded, citations, distinct.size(), invalid);
    }

    /** 供日志与指标判断违规类型 */
    public String violationReason(Result result) {
        if (result.invalid() > 0) {
            return "out_of_range";
        }
        if (result.citations() == 0) {
            return "no_citation";
        }
        return "ok";
    }
}
