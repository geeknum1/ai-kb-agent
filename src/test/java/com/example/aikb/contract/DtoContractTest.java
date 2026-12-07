package com.example.aikb.contract;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 与独立 AI 服务的共享 DTO 契约校验。
 *
 * <p>两个工程各自持有一份 model/dto 的 record，字段顺序与命名必须一致，
 * 否则 JSON 反序列化会在某个入口静默丢字段。快照由 tools/contract-check.ps1
 * 以 AI 服务为基准生成，AI 侧改字段时先跑脚本刷新快照再跑本测试。</p>
 */
class DtoContractTest {

    @Test
    void 共享DTO字段必须与AI服务一致() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/ai-dto-contract.json")) {
            assertTrue(in != null, "缺少 ai-dto-contract.json 契约快照");
            ObjectMapper mapper = new ObjectMapper();
            JsonNode snapshot = mapper.readTree(in);
            List<String> problems = new ArrayList<>();
            snapshot.fieldNames().forEachRemaining(name -> {
                try {
                    Class<?> clazz = resolve(name, snapshot);
                    List<String> actual = Arrays.stream(clazz.getRecordComponents())
                            .map(RecordComponent::getName).toList();
                    List<String> expected = mapper.convertValue(snapshot.get(name),
                            new TypeReference<List<String>>() {
                            });
                    if (!actual.equals(expected)) {
                        problems.add(name + " 业务=" + actual + " AI=" + expected);
                    }
                } catch (Exception e) {
                    problems.add(name + " 无法校验：" + e.getMessage());
                }
            });
            assertTrue(problems.isEmpty(), "与 AI 服务的共享 DTO 发生漂移：" + problems);
        }
    }

    /** 顶层 record 直接按类名找；SourceRef / ToolCallView 这类嵌套 record 按 Parent$Child 找。 */
    private static Class<?> resolve(String name, JsonNode snapshot) throws ClassNotFoundException {
        try {
            return Class.forName("com.example.aikb.model.dto." + name);
        } catch (ClassNotFoundException ignored) {
            var parents = snapshot.fieldNames();
            while (parents.hasNext()) {
                String parent = parents.next();
                if (parent.equals(name)) {
                    continue;
                }
                try {
                    return Class.forName("com.example.aikb.model.dto." + parent + "$" + name);
                } catch (ClassNotFoundException ignoredNested) {
                    // 继续尝试下一个父级
                }
            }
            throw new ClassNotFoundException(name);
        }
    }
}