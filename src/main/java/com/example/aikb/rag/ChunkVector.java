package com.example.aikb.rag;

public record ChunkVector(Long chunkId, Long docId, int chunkIndex, String fileName,
                          String sectionTitle, String text, String tenantId, float[] vector) {
}
