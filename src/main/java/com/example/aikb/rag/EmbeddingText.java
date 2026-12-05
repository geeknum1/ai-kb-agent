package com.example.aikb.rag;

/**
 * 向量化文本构造：把文件名与章节路径拼在正文前再 embeds。
 * 切片正文本身通常不含主题信息（例如「退货需在签收后 7 天内提出」），
 * 带上文档名与章节后，主题类查询的语义匹配明显更稳。
 * 注意：只影响向量化，入库与返回给模型的仍是原始正文。
 */
public final class EmbeddingText {

    private EmbeddingText() {
    }

    public static String of(String fileName, String sectionTitle, String content) {
        StringBuilder builder = new StringBuilder();
        if (fileName != null && !fileName.isBlank()) {
            builder.append(fileName.strip()).append('\n');
        }
        if (sectionTitle != null && !sectionTitle.isBlank()) {
            builder.append(sectionTitle.strip()).append('\n');
        }
        builder.append(content == null ? "" : content);
        return builder.toString();
    }
}
