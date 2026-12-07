package com.example.aikb.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 业务库日志保留期清理：审计日志默认 365 天。
 *
 * <p>检索日志 / 模型调用 / 工具调用三类日志已随知识库引擎迁移到独立 AI 服务的库，
 * 由 AI 服务自己按 180 天清理，业务系统不再跨库删除。</p>
 */
@Slf4j
@Service
public class LogRetentionService {

    private final JdbcTemplate jdbcTemplate;
    private final boolean enabled;
    private final int auditDays;
    private final int batchSize;
    private final int maxPerRun;

    public LogRetentionService(JdbcTemplate jdbcTemplate,
                               @Value("${app.retention.enabled:true}") boolean enabled,
                               @Value("${app.retention.audit-days:365}") int auditDays,
                               @Value("${app.retention.batch-size:2000}") int batchSize,
                               @Value("${app.retention.max-per-run:200000}") int maxPerRun) {
        this.jdbcTemplate = jdbcTemplate;
        this.enabled = enabled;
        this.auditDays = auditDays;
        this.batchSize = batchSize <= 0 ? 2000 : batchSize;
        this.maxPerRun = maxPerRun <= 0 ? 200000 : maxPerRun;
    }

    @Scheduled(cron = "${app.retention.cron:0 30 3 * * *}")
    public void scheduled() {
        if (!enabled) {
            return;
        }
        Map<String, Integer> deleted = run();
        if (!deleted.isEmpty()) {
            log.info("审计日志保留期清理完成：{}", deleted);
        }
    }

    public Map<String, Integer> run() {
        Map<String, Integer> result = new LinkedHashMap<>();
        if (!enabled) {
            return result;
        }
        try {
            int rows = purge("audit_log", LocalDateTime.now().minusDays(auditDays));
            jdbcTemplate.update("DELETE FROM biz_idempotency WHERE create_time < ?",
                    Timestamp.valueOf(LocalDateTime.now().minusDays(7)));
            if (rows > 0) {
                result.put("audit_log", rows);
            }
        } catch (Exception e) {
            log.warn("审计日志清理失败：{}", e.getMessage());
        }
        return result;
    }

    private int purge(String table, LocalDateTime cutoff) {
        int total = 0;
        Timestamp ts = Timestamp.valueOf(cutoff);
        while (total < maxPerRun) {
            int rows = jdbcTemplate.update(
                    "DELETE FROM " + table + " WHERE create_time < ? LIMIT " + batchSize, ts);
            if (rows <= 0) {
                break;
            }
            total += rows;
            if (rows < batchSize) {
                break;
            }
        }
        return total;
    }
}