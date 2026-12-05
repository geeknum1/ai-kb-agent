package com.example.aikb.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 轻量幂等迁移：为存量库补齐 kb_id / enabled 列与默认知识库。
 * 新库由 schema.sql 建表，这里只做兼容，不引入 Flyway 依赖。
 */
@Slf4j
@Component
@Order(0)
@RequiredArgsConstructor
public class SchemaMigrator implements ApplicationRunner {

    private static final String DEFAULT_KB_NAME = "默认知识库";

    private final JdbcTemplate jdbcTemplate;

    @Override
    public void run(ApplicationArguments args) {
        addColumnIfMissing("document_doc", "kb_id", "BIGINT NOT NULL DEFAULT 1");
        addColumnIfMissing("document_doc", "error_message", "VARCHAR(512)");
        addColumnIfMissing("doc_chunk", "enabled", "TINYINT NOT NULL DEFAULT 1");
        addColumnIfMissing("kb_app", "daily_request_limit", "INT");
        addColumnIfMissing("kb_app", "daily_token_limit", "INT");
        addColumnIfMissing("kb_app", "prompt_variables", "TEXT");
        addColumnIfMissing("kb_app", "version", "INT NOT NULL DEFAULT 1");
        ensureFulltextIndex();

        List<String> tenants = jdbcTemplate.queryForList(
                "SELECT DISTINCT tenant_id FROM document_doc WHERE tenant_id IS NOT NULL", String.class);
        if (tenants.isEmpty()) {
            tenants = List.of("east");
        }
        for (String tenant : tenants) {
            Long kbId = ensureDefaultKnowledgeBase(tenant);
            jdbcTemplate.update(
                    "UPDATE document_doc SET kb_id = ? WHERE tenant_id = ? AND (kb_id IS NULL OR kb_id = 0)",
                    kbId, tenant);
        }
        // 存量应用补齐对外 API Key
        jdbcTemplate.update("UPDATE kb_app SET api_key = REPLACE(UUID(), '-', '') "
                + "WHERE api_key IS NULL OR api_key = ''");
        // 存量应用补齐版本号与首个版本快照
        jdbcTemplate.update("UPDATE kb_app SET version = 1 WHERE version IS NULL OR version < 1");
        for (Long appId : jdbcTemplate.queryForList("SELECT id FROM kb_app", Long.class)) {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM kb_app_version WHERE app_id = ? AND version = "
                            + "(SELECT version FROM kb_app WHERE id = ?)",
                    Integer.class, appId, appId);
            if (count != null && count > 0) {
                continue;
            }
            jdbcTemplate.update("INSERT INTO kb_app_version "
                    + "(app_id, version, system_prompt, prompt_variables, created_by, create_time) "
                    + "SELECT id, version, system_prompt, prompt_variables, 'system', NOW() "
                    + "FROM kb_app WHERE id = ?", appId);
        }
    }

    /**
     * 为分段内容建立中文 ngram 全文索引，关键词召回不再全表扫描。
     * 创建失败时保留应用层 BM25 回退，不影响启动。
     */
    private void ensureFulltextIndex() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.statistics "
                        + "WHERE table_schema = DATABASE() AND table_name = 'doc_chunk' "
                        + "AND index_name = 'ft_chunk_content'", Integer.class);
        if (count != null && count > 0) {
            return;
        }
        try {
            jdbcTemplate.execute(
                    "ALTER TABLE doc_chunk ADD FULLTEXT INDEX ft_chunk_content (content) WITH PARSER ngram");
            log.info("数据库迁移：doc_chunk 中文全文索引已创建");
        } catch (Exception e) {
            log.warn("全文索引创建失败，关键词召回将回退应用层 BM25：{}", e.getMessage());
        }
    }

    private void addColumnIfMissing(String table, String column, String definition) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.columns "
                        + "WHERE table_schema = DATABASE() AND table_name = ? AND column_name = ?",
                Integer.class, table, column);
        if (count != null && count > 0) {
            return;
        }
        jdbcTemplate.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
        log.info("数据库迁移：{}.{} 已补充", table, column);
    }

    private Long ensureDefaultKnowledgeBase(String tenant) {
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT id FROM kb_knowledge_base WHERE tenant_id = ? AND name = ? LIMIT 1",
                Long.class, tenant, DEFAULT_KB_NAME);
        if (!ids.isEmpty()) {
            return ids.get(0);
        }
        jdbcTemplate.update(
                "INSERT INTO kb_knowledge_base (name, description, tenant_id, create_time, update_time) "
                        + "VALUES (?, '系统默认知识库', ?, NOW(), NOW())",
                DEFAULT_KB_NAME, tenant);
        Long kbId = jdbcTemplate.queryForObject(
                "SELECT id FROM kb_knowledge_base WHERE tenant_id = ? AND name = ? LIMIT 1",
                Long.class, tenant, DEFAULT_KB_NAME);
        log.info("数据库迁移：已为租户 {} 创建默认知识库 id={}", tenant, kbId);
        return kbId;
    }
}
