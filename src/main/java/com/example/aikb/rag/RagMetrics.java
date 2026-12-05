package com.example.aikb.rag;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * RAG 链路指标：全部走 Micrometer，生产通过 /actuator/prometheus 暴露。
 * <p>
 * 指标命名遵循「域.子系统.动作」，tag 只放低基数维度（scene / outcome / reason），
 * 不放 userId、question 这类高基数标签，避免时序库膨胀。
 */
@Component
public class RagMetrics {

    private final MeterRegistry registry;

    public RagMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    /** 检索耗时与结果形态；outcome=hit 表示有候选进入重排，empty 表示零召回 */
    public void retrieval(String scene, boolean hit, long elapsedMs) {
        Timer.builder("aikb.rag.retrieval")
                .description("知识库检索耗时")
                .tag("scene", scene)
                .tag("outcome", hit ? "hit" : "empty")
                .publishPercentileHistogram()
                .register(registry)
                .record(elapsedMs, TimeUnit.MILLISECONDS);
        if (!hit) {
            counter("aikb.rag.retrieval.empty", "scene", scene).increment();
        }
    }

    /** 一次完整问答的耗时与终态 */
    public void answer(boolean refused, boolean degraded, long elapsedMs) {
        Timer.builder("aikb.rag.answer")
                .description("问答端到端耗时")
                .tag("refused", Boolean.toString(refused))
                .tag("degraded", Boolean.toString(degraded))
                .publishPercentileHistogram()
                .register(registry)
                .record(elapsedMs, TimeUnit.MILLISECONDS);
    }

    /** 拒答：区分「检索无命中」与「模型判定资料不足」 */
    public void refusal(String reason) {
        counter("aikb.rag.refusal", "reason", reason).increment();
    }

    /** 降级：reason=circuit_open / llm_error */
    public void degraded(String reason) {
        counter("aikb.rag.degraded", "reason", reason).increment();
    }

    /** 引用违规：答案出现越界编号或完全没有引用 */
    public void groundingViolation(String reason) {
        counter("aikb.rag.grounding.violation", "reason", reason).increment();
    }

    /** 资料中检测到疑似指令注入的片段数量 */
    public void injectionSuspected(int count) {
        if (count > 0) {
            counter("aikb.security.prompt_injection", "stage", "retrieval").increment(count);
        }
    }

    /** 索引一致性巡检结果：missing=有切片无向量，orphan=有向量无切片 */
    public void indexInconsistency(int missing, int orphans) {
        if (missing > 0) {
            counter("aikb.index.missing", "store", "vector").increment(missing);
        }
        if (orphans > 0) {
            counter("aikb.index.orphan", "store", "vector").increment(orphans);
        }
    }

    /** 无主切片：切片所属文档已删除，检索仍可能命中 */
    public void orphanChunks(int docCount, int chunkCount) {
        counter("aikb.index.orphan_chunk", "unit", "doc").increment(docCount);
        counter("aikb.index.orphan_chunk", "unit", "chunk").increment(chunkCount);
    }

    private Counter counter(String name, String tagKey, String tagValue) {
        return Counter.builder(name).tag(tagKey, tagValue).register(registry);
    }
}
