package com.example.aikb.rag;

public interface EmbeddingClient {

    float[] embed(String text);

    int dimension();
}
