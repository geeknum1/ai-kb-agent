package com.example.aikb.agent.tools;

import com.example.aikb.agent.BusinessDataService;
import com.example.aikb.agent.ToolSupport;
import com.example.aikb.common.BizException;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class CustomerTools {

    private final BusinessDataService businessDataService;
    private final ToolSupport toolSupport;

    @Tool("按客户姓名、客户编号或手机号查询客户档案：客户等级、授信额度、已用额度、"
            + "近 12 个月退货次数与逾期次数、合同主体。售后判断与审批资质场景使用")
    public String queryCustomerProfile(@ToolMemoryId String memoryId,
                                       @P("客户姓名、客户编号或手机号，例如 李娜") String keyword) {
        return toolSupport.run("queryCustomerProfile", keyword, memoryId, () -> {
            BusinessDataService.CustomerInfo customer = businessDataService.findCustomer(keyword)
                    .orElseThrow(() -> new BizException(404, "未找到客户 " + keyword));
            return """
                    客户编号：%s
                    客户姓名：%s
                    联系电话：%s
                    客户等级：%s
                    授信额度：%s 元
                    已用额度：%s 元
                    近 12 月退货次数：%d
                    近 12 月逾期次数：%d
                    合同主体：%s
                    """.formatted(customer.customerId(), customer.name(), customer.phone(),
                    customer.level(), customer.creditLimit(), customer.creditUsed(),
                    customer.returnCount12m(), customer.overdueCount12m(),
                    customer.contractEntity());
        });
    }
}
