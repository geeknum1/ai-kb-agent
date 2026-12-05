package com.example.aikb.agent.tools;

import com.example.aikb.agent.AgentContext;
import com.example.aikb.agent.AgentContextHolder;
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
public class OrderTools {

    private final BusinessDataService businessDataService;
    private final ToolSupport toolSupport;

    @Tool("根据单据编号查询单据详情：状态、金额、客户、联系电话、负责部门。orderNo 为单据编号，例如 SO20240101001")
    public String queryOrderStatus(@ToolMemoryId String memoryId,
                                   @P("单据编号，例如 SO20240101001") String orderNo) {
        return toolSupport.run("queryOrderStatus", orderNo, memoryId, () -> {
            AgentContext context = AgentContextHolder.get(memoryId);
            BusinessDataService.OrderInfo order = businessDataService.findOrder(orderNo)
                    .orElseThrow(() -> new BizException(404, "未找到单据 " + orderNo + "，请核对单号"));
            if (context != null && !order.tenantId().equalsIgnoreCase(context.tenantId())) {
                throw new BizException(403, "无权查看该租户的单据");
            }
            return """
                    单据编号：%s
                    状态：%s
                    客户：%s
                    联系电话：%s
                    金额：%s 元
                    负责部门：%s
                    签收日期：%s
                    商品类目：%s
                    合同主体：%s
                    退货状态：%s
                    """.formatted(order.orderNo(), order.status(), order.customer(),
                    order.phone(), order.amount(), order.department(),
                    order.signedAt() == null ? "未签收" : order.signedAt(),
                    order.category(), order.contractEntity(), order.returnStatus());
        });
    }
}
