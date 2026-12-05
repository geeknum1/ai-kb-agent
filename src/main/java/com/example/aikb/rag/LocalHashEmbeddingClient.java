package com.example.aikb.rag;

/**
 * 本地哈希向量：把中文单字/双字与英文单词做特征哈希，得到固定维度的稀疏向量。
 * 无需任何外部服务即可跑通检索链路；后续切换真实 Embedding 只需调整 ai.embedding.mode。
 */
public class LocalHashEmbeddingClient implements EmbeddingClient {

    private final int dimension;

    public LocalHashEmbeddingClient(int dimension) {
        this.dimension = Math.max(16, dimension);
    }

    @Override
    public int dimension() {
        return dimension;
    }

    @Override
    public float[] embed(String text) {
        float[] vector = new float[dimension];
        if (text == null || text.isBlank()) {
            vector[0] = 1F;
            return vector;
        }
        for (String token : TextTokenizer.tokenize(text)) {
            int hash = token.hashCode();
            int index = Math.floorMod(hash, dimension);
            float sign = ((hash >>> 16) & 1) == 0 ? 1F : -1F;
            vector[index] += sign;
        }
        normalize(vector);
        return vector;
    }

    private void normalize(float[] vector) {
        double sum = 0;
        for (float v : vector) {
            sum += v * v;
        }
        if (sum == 0) {
            vector[0] = 1F;
            return;
        }
        float norm = (float) Math.sqrt(sum);
        for (int i = 0; i < vector.length; i++) {
            vector[i] /= norm;
        }
    }
}
