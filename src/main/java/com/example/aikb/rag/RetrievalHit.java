package com.example.aikb.rag;

public record RetrievalHit(Long docId, String fileName, String sectionTitle, int chunkIndex,
                           double score, String text) {
}
