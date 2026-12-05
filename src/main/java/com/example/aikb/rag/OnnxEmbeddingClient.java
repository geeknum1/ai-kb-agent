package com.example.aikb.rag;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.embedding.onnx.bgesmallzhv15.BgeSmallZhV15EmbeddingModel;
import dev.langchain4j.model.output.Response;

import java.util.ArrayList;
import java.util.List;

/**
 * 本地真实 Embedding：BGE-small-zh-v1.5（ONNX 推理），无需外部服务与 Key。
 * 中文语义检索效果明显优于哈希向量，首次启动会加载模型（约数十 MB）。
 */
public class OnnxEmbeddingClient implements EmbeddingClient {

    private final EmbeddingModel model;

    public OnnxEmbeddingClient() {
        this.model = new BgeSmallZhV15EmbeddingModel();
    }

    @Override
    public float[] embed(String text) {
        return model.embed(text).content().vector();
    }

    /**
     * 批量推理：一次前向处理整批父块，重排阶段冷启动开销从「条数 × 单条耗时」降到单批耗时。
     */
    @Override
    public List<float[]> embedAll(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        List<TextSegment> segments = new ArrayList<>(texts.size());
        for (String text : texts) {
            segments.add(TextSegment.from(text == null ? "" : text));
        }
        Response<List<dev.langchain4j.data.embedding.Embedding>> response = model.embedAll(segments);
        List<float[]> vectors = new ArrayList<>(response.content().size());
        for (dev.langchain4j.data.embedding.Embedding embedding : response.content()) {
            vectors.add(embedding.vector());
        }
        return vectors;
    }

    @Override
    public int dimension() {
        return model.dimension();
    }
}
