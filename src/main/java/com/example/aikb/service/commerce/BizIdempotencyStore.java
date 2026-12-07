package com.example.aikb.service.commerce;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 工具写操作幂等存储。
 *
 * <p>做法是"先抢占再执行"：插入幂等键成功才允许真正写业务表，主键冲突说明
 * 同一请求已经执行过（或正在执行），直接返回首次结果，避免 Agent 重试或网络重发
 * 造成重复建单。抢占成功后如果业务抛异常，会释放键，允许用户修复后重试。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BizIdempotencyStore {

    private static final int TTL_HOURS = 24;

    private final JdbcTemplate jdbcTemplate;

    public Optional<String> find(String key) {
        List<String> rows = jdbcTemplate.queryForList(
                "SELECT response FROM biz_idempotency WHERE idem_key = ? AND create_time > ?",
                String.class, key, Timestamp.valueOf(LocalDateTime.now().minusHours(TTL_HOURS)));
        return rows.stream().filter(s -> s != null && !s.isBlank()).findFirst();
    }

    /** 抢占执行权；返回 false 表示并发或重复请求。 */
    public boolean claim(String key, String tool) {
        try {
            jdbcTemplate.update("INSERT INTO biz_idempotency(idem_key, tool, response) VALUES (?,?,?)",
                    key, tool, "");
            return true;
        } catch (DuplicateKeyException e) {
            log.info("幂等键命中，拦截重复写操作 tool={} key={}", tool, key);
            return false;
        }
    }

    public void complete(String key, String response) {
        jdbcTemplate.update("UPDATE biz_idempotency SET response = ? WHERE idem_key = ?", response, key);
    }

    /** 业务失败时释放，允许用户修正参数后重新提交。 */
    public void release(String key) {
        jdbcTemplate.update("DELETE FROM biz_idempotency WHERE idem_key = ?", key);
    }

    public int purge(int days) {
        return jdbcTemplate.update("DELETE FROM biz_idempotency WHERE create_time < ?",
                Timestamp.valueOf(LocalDateTime.now().minusDays(days)));
    }
}