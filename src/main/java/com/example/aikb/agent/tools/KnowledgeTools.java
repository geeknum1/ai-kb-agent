package com.example.aikb.agent.tools;

import com.example.aikb.agent.AgentContext;
import com.example.aikb.agent.AgentContextHolder;
import com.example.aikb.agent.ToolSupport;
import com.example.aikb.rag.RetrievalHit;
import com.example.aikb.service.RagService;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
public class KnowledgeTools {

    private final RagService ragService;
    private final ToolSupport toolSupport;

    @Tool("检索企业私有知识库，适合回答制度、流程、技术手册类问题。query 为用户问题或检索关键词")
    public String searchKnowledge(@ToolMemoryId String memoryId,
                                  @P("检索问题或关键词") String query) {
        return toolSupport.run("searchKnowledge", query, memoryId, () -> {
            AgentContext context = AgentContextHolder.get(memoryId);
            String tenantId = context == null ? null : context.tenantId();
            List<RetrievalHit> hits = context != null && context.config() != null
                    ? ragService.retrieve(query, 4, tenantId, context.config())
                    : ragService.retrieve(query, 4, tenantId);
            if (hits.isEmpty()) {
                return "知识库中未找到相关资料。";
            }
            StringBuilder builder = new StringBuilder();
            int index = 1;
            for (RetrievalHit hit : hits) {
                builder.append('[').append(index++).append("] 来源：").append(hit.fileName());
                if (hit.sectionTitle() != null && !hit.sectionTitle().isBlank()) {
                    builder.append(" / ").append(hit.sectionTitle());
                }
                builder.append('\n').append(hit.text()).append("\n\n");
            }
            return builder.toString().trim();
        });
    }
}
