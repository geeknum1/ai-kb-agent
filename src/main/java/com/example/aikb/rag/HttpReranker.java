package com.example.aikb.rag;

import com.example.aikb.config.AiProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 远程重排：把候选切片发给外部 rerank 服务（如 bge-reranker），按返回分数重排。
 * 协议：POST {query, documents:[text...]} -> {results:[{index, score}...]}
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class HttpReranker {

    private final AiProperties aiProperties;
    private final ObjectMapper objectMapper;

    public List<Reranker.RankedChunk> rerank(String query, List<ScoredChunk> candidates,
                                             double semanticWeight, double lexicalWeight) {
        AiProperties.Rerank config = aiProperties.getRag().getRerank();
        if (config.getEndpoint() == null || config.getEndpoint().isBlank()) {
            throw new IllegalStateException("未配置远程重排地址");
        }
        List<ScoredChunk> limited = candidates.size() <= config.getMaxDocuments()
                ? candidates : candidates.subList(0, config.getMaxDocuments());

        ObjectNode payload = objectMapper.createObjectNode();
        payload.put("query", query);
        ArrayNode documents = payload.putArray("documents");
        for (ScoredChunk candidate : limited) {
            documents.add(candidate.chunk().text());
        }

        HttpResponse<String> response;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(config.getEndpoint()))
                    .timeout(Duration.ofSeconds(Math.max(1, config.getTimeoutSeconds())))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
                    .build();
            response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            throw new IllegalStateException("远程重排请求失败：" + e.getMessage(), e);
        }
        if (response.statusCode() != 200) {
            throw new IllegalStateException("远程重排返回 HTTP " + response.statusCode());
        }

        try {
            JsonNode results = objectMapper.readTree(response.body()).path("results");
            if (!results.isArray() || results.isEmpty()) {
                throw new IllegalStateException("远程重排返回空结果");
            }
            Map<Integer, Double> scores = new HashMap<>();
            for (JsonNode item : results) {
                int index = item.path("index").asInt(-1);
                double score = item.path("score").asDouble(Double.NaN);
                if (index >= 0 && index < limited.size() && !Double.isNaN(score)) {
                    scores.put(index, score);
                }
            }
            if (scores.isEmpty()) {
                throw new IllegalStateException("远程重排结果无法解析");
            }
            List<Reranker.RankedChunk> ranked = new ArrayList<>(scores.size());
            for (int index = 0; index < limited.size(); index++) {
                Double score = scores.get(index);
                if (score == null) {
                    continue;
                }
                ScoredChunk candidate = limited.get(index);
                ranked.add(new Reranker.RankedChunk(candidate.chunk(), score,
                        candidate.score(), 0D));
            }
            ranked.sort(Comparator.comparingDouble(Reranker.RankedChunk::score).reversed());
            return ranked;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("远程重排结果解析失败：" + e.getMessage(), e);
        }
    }
}
