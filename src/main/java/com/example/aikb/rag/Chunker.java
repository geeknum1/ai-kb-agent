package com.example.aikb.rag;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 切片器：支持固定长度与「语义/标题层级」两种策略。
 * 语义策略优先在 Markdown 标题、段落边界切分，超长段落再按长度二次拆分。
 */
@Component
public class Chunker {

    private static final String DEFAULT_SECTION = "正文";

    public List<ChunkPiece> chunk(String text, int size, int overlap, String strategy) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        if ("fixed".equalsIgnoreCase(strategy)) {
            return fixedChunk(text, size, overlap, DEFAULT_SECTION);
        }
        return semanticChunk(text, size, overlap);
    }

    private List<ChunkPiece> semanticChunk(String text, int size, int overlap) {
        List<ChunkPiece> result = new ArrayList<>();
        List<Section> sections = splitSections(text);
        for (Section section : sections) {
            List<String> paragraphs = splitParagraphs(section.body());
            StringBuilder buffer = new StringBuilder();
            for (String paragraph : paragraphs) {
                if (paragraph.length() > size) {
                    flush(result, buffer, section.title());
                    result.addAll(fixedChunk(paragraph, size, overlap, section.title()));
                    continue;
                }
                if (buffer.length() > 0 && buffer.length() + paragraph.length() + 2 > size) {
                    flush(result, buffer, section.title());
                }
                if (buffer.length() > 0) {
                    buffer.append("\n\n");
                }
                buffer.append(paragraph);
            }
            flush(result, buffer, section.title());
        }
        return result;
    }

    private List<Section> splitSections(String text) {
        List<Section> sections = new ArrayList<>();
        String currentTitle = DEFAULT_SECTION;
        StringBuilder body = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            if (line.trim().startsWith("#")) {
                String title = line.replaceAll("^#+\\s*", "").trim();
                if (body.toString().trim().length() > 0) {
                    sections.add(new Section(currentTitle, body.toString()));
                }
                body.setLength(0);
                currentTitle = title.isEmpty() ? DEFAULT_SECTION : title;
            } else {
                body.append(line).append('\n');
            }
        }
        if (body.toString().trim().length() > 0) {
            sections.add(new Section(currentTitle, body.toString()));
        }
        return sections;
    }

    private List<String> splitParagraphs(String body) {
        List<String> paragraphs = new ArrayList<>();
        for (String piece : body.split("\\n{2,}")) {
            String trimmed = piece.trim();
            if (!trimmed.isEmpty()) {
                paragraphs.add(trimmed);
            }
        }
        return paragraphs;
    }

    private List<ChunkPiece> fixedChunk(String text, int size, int overlap, String title) {
        List<ChunkPiece> pieces = new ArrayList<>();
        int chunkSize = Math.max(50, size);
        int chunkOverlap = Math.max(0, Math.min(overlap, chunkSize / 2));
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(start + chunkSize, text.length());
            String piece = text.substring(start, end).trim();
            if (!piece.isEmpty()) {
                pieces.add(new ChunkPiece(piece, title));
            }
            if (end == text.length()) {
                break;
            }
            start = end - chunkOverlap;
        }
        return pieces;
    }

    private void flush(List<ChunkPiece> result, StringBuilder buffer, String title) {
        String piece = buffer.toString().trim();
        if (!piece.isEmpty()) {
            result.add(new ChunkPiece(piece, title));
        }
        buffer.setLength(0);
    }

    private record Section(String title, String body) {
    }
}
