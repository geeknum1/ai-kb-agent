package com.example.aikb.agent.tools;

import com.example.aikb.agent.BusinessDataService;
import com.example.aikb.agent.ToolSupport;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
public class RuleTools {

    private final BusinessDataService businessDataService;
    private final ToolSupport toolSupport;

    @Tool("查询企业制度或业务规则。ruleCode 可以是规则编码 REFUND_7D、CREDIT_LIMIT、INVOICE_RULE，"
            + "也可以是关键词，例如 退货、授信、发票、开票")
    public String queryRule(@ToolMemoryId String memoryId,
                            @P("规则编码或关键词") String ruleCode) {
        return toolSupport.run("queryRule", ruleCode, memoryId, () -> {
            List<BusinessDataService.RuleInfo> matched = businessDataService.searchRules(ruleCode);
            if (matched.isEmpty()) {
                return "未找到匹配的规则：" + ruleCode
                        + "。可尝试 REFUND_7D、CREDIT_LIMIT、INVOICE_RULE。";
            }
            StringBuilder builder = new StringBuilder();
            for (BusinessDataService.RuleInfo rule : matched) {
                builder.append("规则编码：").append(rule.code()).append('\n')
                        .append("规则名称：").append(rule.name()).append('\n')
                        .append("规则内容：").append(rule.content()).append("\n\n");
            }
            return builder.toString().trim();
        });
    }
}
