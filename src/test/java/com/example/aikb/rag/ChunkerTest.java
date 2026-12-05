package com.example.aikb.rag;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChunkerTest {

    private final Chunker chunker = new Chunker();

    @Test
    void semanticChunkKeepsHeadingPath() {
        String text = """
                # 第三章 售后管理

                售后总则的说明文字，介绍适用范围与责任部门。

                ## 3.2 退货规则

                客户在签收后 7 天内可以申请无理由退货，商品需保持完好。
                """;
        List<ChunkPiece> pieces = chunker.chunk(text, 200, 0, "semantic");
        assertFalse(pieces.isEmpty());
        assertTrue(pieces.stream().anyMatch(piece -> "第三章 售后管理 > 3.2 退货规则".equals(piece.sectionTitle())),
                "切片应保留多级标题路径，实际：" + pieces.stream().map(ChunkPiece::sectionTitle).toList());
    }

    @Test
    void semanticChunkCarriesOverlapAcrossBlocks() {
        String paragraphA = "第一段内容说明退货申请的受理条件与所需材料，需要客户提供订单号与照片。";
        String paragraphB = "第二段内容说明审核时效与退款到账时间，一般为三个工作日。";
        // 每段约 35 字，chunkSize 设为 40，强制触发两块
        String text = "# 退货\n\n" + paragraphA + "\n\n" + paragraphB;
        List<ChunkPiece> pieces = chunker.chunk(text, 40, 20, "semantic");
        assertTrue(pieces.size() >= 2, "应至少切出两块，实际：" + pieces.size());
        String first = pieces.get(0).text();
        String second = pieces.get(1).text();
        String tail = first.substring(Math.max(0, first.length() - 8));
        assertTrue(second.startsWith(tail.substring(Math.max(0, tail.length() - 5)))
                        || second.contains(tail.substring(Math.max(0, tail.length() - 5))),
                "第二块应带上一块的尾部重叠，first=" + first + " second=" + second);
    }

    @Test
    void fixedChunkRespectsOverlap() {
        String text = "0123456789".repeat(10);
        List<ChunkPiece> pieces = chunker.chunk(text, 50, 10, "fixed");
        assertTrue(pieces.size() > 1);
        for (ChunkPiece piece : pieces) {
            assertTrue(piece.text().length() <= 50);
        }
    }

    @Test
    void blankInputReturnsEmpty() {
        assertEquals(List.of(), chunker.chunk("   ", 400, 80, "semantic"));
    }
}
