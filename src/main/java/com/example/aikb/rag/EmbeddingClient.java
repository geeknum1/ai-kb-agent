package com.example.aikb.rag;

import java.util.ArrayList;
import java.util.List;

public interface EmbeddingClient {

    float[] embed(String text);

    int dimension();

    /**
     * 批量向量化。ONNX 实现走单次前向，比逐条推理快数倍；
     * 其它实现退回逐条，保证语义一致。
     */
    default List<float[]> embedAll(List<String> texts) {
        List<float[]> vectors = new ArrayList<>(texts.size());
        for (String text : texts) {
            vectors.add(embed(text));
        }
        return vectors;
    }
}
