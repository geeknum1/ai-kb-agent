package com.example.aikb.rag;

import com.example.aikb.config.AiProperties;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * PostgreSQL + pgvector 向量存储：单表按 chunk 维度建模，检索按 tenant_id 过滤。
 * 切换方式：ai.vector.store=pgvector，并配置 ai.vector.pgvector.url。
 * 初始化时自动创建 vector 扩展、表和 tenant_id 索引。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "ai.vector.store", havingValue = "pgvector")
public class PgVectorVectorStore implements VectorStore {

    private static final int BATCH_SIZE = 200;
    private static final int MAX_TOP_K = 100;

    private final HikariDataSource dataSource;
    private final String table;
    private final int dimension;

    public PgVectorVectorStore(AiProperties properties, EmbeddingClient embeddingClient) {
        AiProperties.PgVector config = properties.getVector().getPgvector();
        this.table = sanitizeTable(config.getTable());
        this.dimension = embeddingClient.dimension();

        HikariConfig hikari = new HikariConfig();
        hikari.setJdbcUrl(config.getUrl());
        hikari.setUsername(config.getUsername());
        hikari.setPassword(config.getPassword());
        hikari.setMaximumPoolSize(8);
        hikari.setPoolName("pgvector-pool");
        this.dataSource = new HikariDataSource(hikari);

        try {
            ensureTable();
            log.info("PGVector 向量库已就绪：{}，表 {}，维度 {}", config.getUrl(), table, dimension);
        } catch (SQLException e) {
            this.dataSource.close();
            throw new IllegalStateException("PGVector 初始化失败，请检查 ai.vector.pgvector 配置与 vector 扩展："
                    + e.getMessage(), e);
        }
    }

    private void ensureTable() throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE EXTENSION IF NOT EXISTS vector");
            statement.execute("CREATE TABLE IF NOT EXISTS " + table + " ("
                    + "id BIGINT PRIMARY KEY, "
                    + "doc_id BIGINT NOT NULL, "
                    + "chunk_index INTEGER NOT NULL, "
                    + "file_name VARCHAR(512), "
                    + "section_title VARCHAR(512), "
                    + "content TEXT, "
                    + "tenant_id VARCHAR(64), "
                    + "embedding vector(" + dimension + "))");
            statement.execute("CREATE INDEX IF NOT EXISTS " + table + "_tenant_idx ON " + table + " (tenant_id)");
            statement.execute("CREATE INDEX IF NOT EXISTS " + table + "_doc_idx ON " + table + " (doc_id)");
            statement.execute("CREATE INDEX IF NOT EXISTS " + table + "_embedding_idx ON " + table
                    + " USING hnsw (embedding vector_cosine_ops)");
        }
    }

    @Override
    public void addAll(Collection<ChunkVector> vectors) {
        if (vectors == null || vectors.isEmpty()) {
            return;
        }
        String sql = "INSERT INTO " + table
                + " (id, doc_id, chunk_index, file_name, section_title, content, tenant_id, embedding)"
                + " VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS vector))"
                + " ON CONFLICT (id) DO UPDATE SET"
                + " doc_id = EXCLUDED.doc_id, chunk_index = EXCLUDED.chunk_index,"
                + " file_name = EXCLUDED.file_name, section_title = EXCLUDED.section_title,"
                + " content = EXCLUDED.content, tenant_id = EXCLUDED.tenant_id,"
                + " embedding = EXCLUDED.embedding";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            int pending = 0;
            for (ChunkVector vector : vectors) {
                if (vector.vector() == null || vector.vector().length == 0) {
                    log.warn("切片 {} 缺少向量，跳过写入", vector.chunkId());
                    continue;
                }
                statement.setLong(1, vector.chunkId());
                statement.setLong(2, vector.docId());
                statement.setInt(3, vector.chunkIndex());
                statement.setString(4, truncate(vector.fileName(), 512));
                statement.setString(5, truncate(vector.sectionTitle(), 512));
                statement.setString(6, vector.text());
                statement.setString(7, truncate(vector.tenantId(), 64));
                statement.setString(8, toLiteral(vector.vector()));
                statement.addBatch();
                if (++pending % BATCH_SIZE == 0) {
                    statement.executeBatch();
                }
            }
            statement.executeBatch();
        } catch (SQLException e) {
            throw new IllegalStateException("写入 PGVector 失败：" + e.getMessage(), e);
        }
    }

    @Override
    public void removeByDocId(Long docId) {
        if (docId == null) {
            return;
        }
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "DELETE FROM " + table + " WHERE doc_id = ?")) {
            statement.setLong(1, docId);
            statement.executeUpdate();
        } catch (SQLException e) {
            log.error("删除 PGVector 切片失败，docId={}：{}", docId, e.getMessage());
        }
    }

    @Override
    public void removeByChunkIds(Collection<Long> chunkIds) {
        if (chunkIds == null || chunkIds.isEmpty()) {
            return;
        }
        List<Long> ids = new ArrayList<>(chunkIds);
        final int batch = 500;
        try (Connection connection = dataSource.getConnection()) {
            for (int start = 0; start < ids.size(); start += batch) {
                List<Long> slice = ids.subList(start, Math.min(start + batch, ids.size()));
                StringBuilder in = new StringBuilder();
                for (int i = 0; i < slice.size(); i++) {
                    if (i > 0) {
                        in.append(',');
                    }
                    in.append(slice.get(i));
                }
                try (PreparedStatement statement = connection.prepareStatement(
                        "DELETE FROM " + table + " WHERE id IN (" + in + ")")) {
                    statement.executeUpdate();
                }
            }
        } catch (SQLException e) {
            log.error("删除 PGVector 切片失败：{}", e.getMessage());
        }
    }

    @Override
    public void clear() {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("TRUNCATE TABLE " + table);
            log.info("已清空 PGVector 表 {}", table);
        } catch (SQLException e) {
            throw new IllegalStateException("清空 PGVector 表失败：" + e.getMessage(), e);
        }
    }

    @Override
    public int size() {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT count(*) FROM " + table)) {
            return resultSet.next() ? resultSet.getInt(1) : 0;
        } catch (SQLException e) {
            log.warn("统计 PGVector 切片数失败：{}", e.getMessage());
            return -1;
        }
    }

    @Override
    public boolean supportsFullScan() {
        return false;
    }

    @Override
    public List<Long> ids() {
        List<Long> ids = new ArrayList<>();
        String sql = "SELECT id FROM " + table + " ORDER BY id";
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            while (resultSet.next()) {
                ids.add(resultSet.getLong(1));
            }
        } catch (SQLException e) {
            log.warn("列举 PGVector 切片 id 失败：{}", e.getMessage());
            return null;
        }
        return ids;
    }

    @Override
    public boolean persistent() {
        return true;
    }

    @Override
    public List<ScoredChunk> search(float[] query, int topK, double minScore, String tenantId) {
        return search(query, topK, minScore, tenantId, null);
    }

    @Override
    public List<ScoredChunk> search(float[] query, int topK, double minScore, String tenantId,
                                    Collection<Long> docIds) {
        if (query == null || query.length == 0) {
            return List.of();
        }
        if (docIds != null && docIds.isEmpty()) {
            return List.of();
        }
        boolean filterTenant = tenantId != null && !tenantId.isBlank();
        int limit = Math.max(1, Math.min(topK, MAX_TOP_K));
        List<String> conditions = new ArrayList<>(2);
        if (filterTenant) {
            conditions.add("tenant_id = ?");
        }
        if (docIds != null) {
            StringBuilder docFilter = new StringBuilder("doc_id IN (");
            int i = 0;
            for (Long docId : docIds) {
                if (i++ > 0) {
                    docFilter.append(',');
                }
                docFilter.append(docId);
            }
            docFilter.append(')');
            conditions.add(docFilter.toString());
        }
        String where = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
        String sql = "SELECT id, doc_id, chunk_index, file_name, section_title, content, tenant_id,"
                + " 1 - (embedding <=> CAST(? AS vector)) AS score FROM " + table
                + where + " ORDER BY score DESC LIMIT ?";

        List<ScoredChunk> hits = new ArrayList<>();
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            int index = 1;
            statement.setString(index++, toLiteral(query));
            if (filterTenant) {
                statement.setString(index++, tenantId);
            }
            statement.setInt(index, limit);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    double score = resultSet.getDouble("score");
                    if (score < minScore) {
                        continue;
                    }
                    ChunkVector chunk = new ChunkVector(
                            resultSet.getLong("id"),
                            resultSet.getLong("doc_id"),
                            resultSet.getInt("chunk_index"),
                            resultSet.getString("file_name"),
                            resultSet.getString("section_title"),
                            resultSet.getString("content"),
                            resultSet.getString("tenant_id"),
                            new float[0]);
                    hits.add(new ScoredChunk(chunk, score));
                }
            }
        } catch (SQLException e) {
            log.error("PGVector 检索失败：{}", e.getMessage());
            return List.of();
        }
        return hits;
    }

    @PreDestroy
    public void close() {
        if (dataSource != null && !dataSource.isClosed()) {
            dataSource.close();
        }
    }

    private static String sanitizeTable(String name) {
        String value = name == null ? "" : name.trim();
        if (!value.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            throw new IllegalArgumentException("非法的 PGVector 表名：" + name);
        }
        return value;
    }

    private static String toLiteral(float[] values) {
        StringBuilder builder = new StringBuilder(values.length * 8 + 2);
        builder.append('[');
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(values[i]);
        }
        return builder.append(']').toString();
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
