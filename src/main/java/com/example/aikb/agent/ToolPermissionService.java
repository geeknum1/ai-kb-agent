package com.example.aikb.agent;

import org.springframework.stereotype.Component;

import java.util.Set;

@Component
public class ToolPermissionService {

    private static final Set<String> TENANT_TOOLS = Set.of("queryOrderStatus", "queryRule");

    public boolean isAllowed(AgentContext context, String toolName) {
        if (context == null) {
            return false;
        }
        if ("guest".equalsIgnoreCase(context.userId())) {
            return false;
        }
        if (TENANT_TOOLS.contains(toolName)) {
            return context.tenantId() != null && !context.tenantId().isBlank();
        }
        return true;
    }
}
