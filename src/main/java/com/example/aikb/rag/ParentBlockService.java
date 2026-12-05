package com.example.aikb.rag;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.example.aikb.mapper.DocChunkMapper;
import com.example.aikb.model.entity.DocChunk;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 父块（parent block）构建：切片负责召回，父块负责喂给模型。
 * <p>
 * 两种粒度，用途不同：
 * <ul>
 *   <li>{@link #narrowText} —— 同小节 ±1 片，≤{@value #NARROW_MAX_CHARS} 字，用于语义重排打分：
 *       范围小、主题集中，相似度更可辨</li>
 *   <li>{@link #parentText} —— 同一级章节 ±2 片，≤{@value #MAX_CHARS} 字，用于拼提示词：
 *       把被切散的条件、步骤、代码补回来</li>
 * </ul>
 * 粒度混用的代价很直观：拿整章去算相似度，长章节会被过度偏好，doc_recall 反而下降。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ParentBlockService {

    /** 提示词用的父块上限 */
    private static final int MAX_CHARS = 1500;
    /** 提示词用的扩展半径（同一级章节内） */
    private static final int NEIGHBOR_RADIUS = 2;
    /** 重排打分的窄父块上限 */
    private static final int NARROW_MAX_CHARS = 700;
    /** 重排打分的扩展半径（同一小节内） */
    private static final int NARROW_RADIUS = 1;
    /** 缓存条数与过期时间 */
    private static final int CACHE_LIMIT = 4000;
    private static final long CACHE_TTL_MS = 5 * 60 * 1000L;

    private final DocChunkMapper docChunkMapper;

    private final Map<String, CacheEntry> cache = boundedCache();
    private final Map<String, CacheEntry> narrowCache = boundedCache();

    private static Map<String, CacheEntry> boundedCache() {
        return Collections.synchronizedMap(new LinkedHashMap<>(256, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> eldest) {
                return size() > CACHE_LIMIT;
            }
        });
    }

    /**
     * 提示词用父块：同一级章节、命中切片为中心、±{@value #NEIGHBOR_RADIUS} 片。
     */
    public String parentText(Long docId, int chunkIndex, String sectionTitle, String fallback) {
        return textOf(docId, chunkIndex, sectionTitle, fallback, cache, true,
                NEIGHBOR_RADIUS, MAX_CHARS);
    }

    /**
     * 重排用窄父块：同一小节、±{@value #NARROW_RADIUS} 片。
     */
    public String narrowText(Long docId, int chunkIndex, String sectionTitle, String fallback) {
        return textOf(docId, chunkIndex, sectionTitle, fallback, narrowCache, false,
                NARROW_RADIUS, NARROW_MAX_CHARS);
    }

    private String textOf(Long docId, int chunkIndex, String sectionTitle, String fallback,
                          Map<String, CacheEntry> target, boolean chapterLevel,
                          int radius, int maxChars) {
        if (docId == null) {
            return fallback;
        }
        String key = docId + "|" + chunkIndex + "|" + (sectionTitle == null ? "" : sectionTitle);
        CacheEntry cached = target.get(key);
        long now = System.currentTimeMillis();
        if (cached != null && now - cached.timestamp < CACHE_TTL_MS) {
            return cached.text;
        }
        String text;
        try {
            text = load(docId, chunkIndex, sectionTitle, fallback, chapterLevel, radius, maxChars);
        } catch (Exception e) {
            log.debug("父块加载失败，退回切片文本：doc={} index={} err={}", docId, chunkIndex, e.getMessage());
            text = fallback;
        }
        target.put(key, new CacheEntry(text, now));
        return text;
    }

    private String load(Long docId, int chunkIndex, String sectionTitle, String fallback,
                        boolean chapterLevel, int radius, int maxChars) {
        QueryWrapper<DocChunk> wrapper = new QueryWrapper<>();
        wrapper.eq("doc_id", docId)
                .between("chunk_index", chunkIndex - radius, chunkIndex + radius)
                .orderByAsc("chunk_index");
        List<DocChunk> rows = docChunkMapper.selectList(wrapper);
        if (rows == null || rows.isEmpty()) {
            return fallback;
        }
        List<DocChunk> chunks = new ArrayList<>();
        for (DocChunk row : rows) {
            if (sameScope(row.getSectionTitle(), sectionTitle, chapterLevel)) {
                chunks.add(row);
            }
        }
        if (chunks.isEmpty()) {
            return fallback;
        }
        DocChunk center = null;
        for (DocChunk chunk : chunks) {
            if (chunk.getChunkIndex() != null && chunk.getChunkIndex() == chunkIndex) {
                center = chunk;
                break;
            }
        }
        return center == null ? fallback : buildText(chunks, center, radius, maxChars);
    }

    private static boolean sameScope(String candidate, String target, boolean chapterLevel) {
        if (!chapterLevel) {
            return candidate == null ? target == null : candidate.equals(target);
        }
        String a = chapterOf(candidate);
        String b = chapterOf(target);
        return a.isEmpty() || a.equals(b);
    }

    /** 取标题的一级章节：「A > B > C」→「A」 */
    private static String chapterOf(String sectionTitle) {
        if (sectionTitle == null || sectionTitle.isBlank()) {
            return "";
        }
        int idx = sectionTitle.indexOf('>');
        return (idx > 0 ? sectionTitle.substring(0, idx) : sectionTitle).trim();
    }

    private static String buildText(List<DocChunk> chunks, DocChunk center, int radius, int maxChars) {
        if (center.getChunkIndex() == null) {
            return center.getContent();
        }
        int chunkIndex = center.getChunkIndex();
        List<DocChunk> ordered = new ArrayList<>();
        ordered.add(center);
        for (int step = 1; step <= radius; step++) {
            DocChunk after = find(chunks, chunkIndex + step);
            if (after != null) {
                ordered.add(after);
            }
            DocChunk before = find(chunks, chunkIndex - step);
            if (before != null) {
                ordered.add(0, before);
            }
        }
        StringBuilder builder = new StringBuilder();
        for (DocChunk chunk : ordered) {
            String content = chunk.getContent();
            if (content == null || content.isBlank()) {
                continue;
            }
            if (builder.length() > 0 && builder.length() + content.length() > maxChars) {
                break;
            }
            if (builder.length() > 0) {
                builder.append("\n");
            }
            builder.append(content);
        }
        String text = builder.toString().trim();
        return text.isEmpty() ? center.getContent() : text;
    }

    private static DocChunk find(List<DocChunk> chunks, int chunkIndex) {
        for (DocChunk chunk : chunks) {
            if (chunk.getChunkIndex() != null && chunk.getChunkIndex() == chunkIndex) {
                return chunk;
            }
        }
        return null;
    }

    /** 父块窗口标识，用于提示词阶段避免同一段上下文重复拼接 */
    public String windowKey(Long docId, int chunkIndex) {
        return docId + "#" + (chunkIndex / (NEIGHBOR_RADIUS * 2 + 1));
    }

    /**
     * 预热：一次性把全库「窄父块」文本灌进缓存，并返回去重后的文本列表供批量向量化。
     * 只对中小知识库执行，超大库仍走查询时按需构建。
     */
    public List<String> warmUp(int maxChunks) {
        List<DocChunk> chunks;
        try {
            Long total = docChunkMapper.selectCount(new QueryWrapper<DocChunk>().eq("enabled", true));
            if (total == null || total == 0 || total > maxChunks) {
                log.info("父块预热跳过：切片数 {}（上限 {}）", total, maxChunks);
                return List.of();
            }
            chunks = docChunkMapper.selectList(new QueryWrapper<DocChunk>()
                    .eq("enabled", true)
                    .orderByAsc("doc_id")
                    .orderByAsc("chunk_index"));
        } catch (Exception e) {
            log.warn("父块预热查询失败，跳过：{}", e.getMessage());
            return List.of();
        }
        Map<String, List<DocChunk>> groups = new LinkedHashMap<>();
        for (DocChunk chunk : chunks) {
            // 窄父块按小节分组，与 narrowText 的取数口径一致
            String key = chunk.getDocId() + "|" + (chunk.getSectionTitle() == null ? "" : chunk.getSectionTitle());
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(chunk);
        }
        List<String> texts = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        long now = System.currentTimeMillis();
        for (List<DocChunk> group : groups.values()) {
            for (DocChunk chunk : group) {
                String text = buildText(group, chunk, NARROW_RADIUS, NARROW_MAX_CHARS);
                if (text == null || text.isEmpty()) {
                    continue;
                }
                String cacheKey = chunk.getDocId() + "|" + chunk.getChunkIndex() + "|"
                        + (chunk.getSectionTitle() == null ? "" : chunk.getSectionTitle());
                narrowCache.put(cacheKey, new CacheEntry(text, now));
                if (seen.add(text)) {
                    texts.add(text);
                }
            }
        }
        log.info("父块预热完成：{} 个切片 -> {} 段窄父块文本", chunks.size(), texts.size());
        return texts;
    }

    public void clearCache() {
        cache.clear();
        narrowCache.clear();
    }

    private record CacheEntry(String text, long timestamp) {
    }
}
