package com.example.aikb.rag;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 重排后的收尾策略：文档级聚焦 + 相对分数截断。
 *
 * <p>背景：top5 里平均有 2 个以上槽位被「与问题沾边但并非答案所在文档」的零散切片占据
 * （context_precision 长期偏低的主因）。单条切片分差很小时，逐条排序分不清「整篇都相关」
 * 和「只有一条碰巧相关」，这里用文档级聚合分把前者顶上来，再把明显掉队的尾部截掉。
 */
public final class PostRankPolicy {

    private PostRankPolicy() {
    }

    /**
     * 文档级聚焦：final = (1-beta)*chunkScore + beta*docAgg，
     * docAgg 取该文档在候选中最高两条切片的均值——只看一条会把偶然高分放大，
     * 看全部又会被长文档的弱相关切片稀释，两条是折中。
     * 输入须已按分数降序；beta<=0 时原样返回。
     */
    public static List<Reranker.RankedChunk> docFocus(List<Reranker.RankedChunk> ranked, double beta) {
        if (ranked == null || ranked.size() < 2 || beta <= 0D) {
            return ranked;
        }
        Map<Long, List<Double>> byDoc = new LinkedHashMap<>();
        for (Reranker.RankedChunk item : ranked) {
            byDoc.computeIfAbsent(item.chunk().docId(), k -> new ArrayList<>(2)).add(item.score());
        }
        Map<Long, Double> docAgg = new LinkedHashMap<>();
        for (Map.Entry<Long, List<Double>> entry : byDoc.entrySet()) {
            List<Double> scores = entry.getValue(); // 已按降序进入
            double agg = scores.size() >= 2 ? (scores.get(0) + scores.get(1)) / 2D : scores.get(0);
            docAgg.put(entry.getKey(), agg);
        }
        List<Reranker.RankedChunk> focused = new ArrayList<>(ranked.size());
        for (Reranker.RankedChunk item : ranked) {
            double score = (1D - beta) * item.score() + beta * docAgg.get(item.chunk().docId());
            focused.add(new Reranker.RankedChunk(item.chunk(), score,
                    item.semanticScore(), item.lexicalScore()));
        }
        focused.sort(Comparator.comparingDouble(Reranker.RankedChunk::score).reversed());
        return focused;
    }

    /**
    /**
     * 文档锚定：给首位切片所在的「锚文档」保留固定配额，剩余槽位按全局顺序回填。
     *
     * <p>动机：docFocus 只是把整篇相关的文档整体上抬，槽位仍平均分配给 4~5 个文档，
     * 于是「答案只在一篇里」的题 topK 里至少 4 个槽位是别的文档的零散切片。
     * 但完全只留锚文档会误伤「锚文档选错、正确切片排在 2~4 位」的题（实测 chunk_recall 0.86→0.80），
     * 因此按配额保留：配额内的锚切片先占位，剩余槽位仍按全局分数回填，正确切片有机会挤回来。
     *
     * @param quota 锚文档至少占用的槽位数，<=0 或 >=topK 时不生效
     * @param minGap 锚文档领先幅度门槛（首位切片分须 >= (1+minGap) * 其他文档最高分），<=0 不做门槛
     * @param topK  需要的条数
     */
    public static List<Reranker.RankedChunk> docAnchor(List<Reranker.RankedChunk> ranked, int topK,
                                                       int quota, double minGap) {
        if (ranked == null || ranked.size() < 2 || quota <= 0 || quota >= topK) {
            return ranked;
        }
        Long anchorDoc = ranked.get(0).chunk().docId();
        if (minGap > 0D) {
            double otherBest = 0D;
            for (Reranker.RankedChunk item : ranked) {
                if (!item.chunk().docId().equals(anchorDoc)) {
                    otherBest = Math.max(otherBest, item.score());
                }
            }
            // 领先不够明显说明首篇文档只是偶然胜出，此时保持全局排序，避免把正确答案挤出窗口
            if (ranked.get(0).score() < otherBest * (1D + minGap)) {
                return ranked;
            }
        }
        List<Reranker.RankedChunk> out = new ArrayList<>(Math.min(topK, ranked.size()));
        Set<Long> taken = new HashSet<>();
        for (Reranker.RankedChunk item : ranked) {
            if (out.size() >= quota) {
                break;
            }
            if (item.chunk().docId().equals(anchorDoc)) {
                out.add(item);
                taken.add(item.chunk().chunkId());
            }
        }
        for (Reranker.RankedChunk item : ranked) {
            if (out.size() >= topK) {
                break;
            }
            if (taken.contains(item.chunk().chunkId())) {
                continue;
            }
            out.add(item);
        }
        return out;
    }
    /**
     * 相对分数截断：只保留 score >= ratio*topScore 的条目，至少保留第 1 条。
     * 与绝对阈值（minScore）互补：绝对阈值挡「整体都不相关」，相对截断挡「头部明确、尾部凑数」。
     * ratio<=0 时原样返回；输入须已按分数降序。
     */
    public static List<Reranker.RankedChunk> cutoff(List<Reranker.RankedChunk> sorted, double ratio) {
        if (sorted == null || sorted.size() < 2 || ratio <= 0D) {
            return sorted;
        }
        double floor = sorted.get(0).score() * ratio;
        List<Reranker.RankedChunk> kept = new ArrayList<>();
        for (Reranker.RankedChunk item : sorted) {
            if (item.score() < floor) {
                break;
            }
            kept.add(item);
        }
        return kept.isEmpty() ? List.of(sorted.get(0)) : kept;
    }
}
