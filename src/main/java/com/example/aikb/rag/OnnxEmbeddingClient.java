package com.example.aikb.rag;

import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.embedding.onnx.bgesmallzhv15.BgeSmallZhV15EmbeddingModel;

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

    @Override
    public int dimension() {
        return model.dimension();
    }
}
