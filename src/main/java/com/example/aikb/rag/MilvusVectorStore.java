package com.example.aikb.rag;

import com.example.aikb.config.AiProperties;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.milvus.v2.client.ConnectConfig;
import io.milvus.v2.client.MilvusClientV2;
import io.milvus.v2.common.DataType;
import io.milvus.v2.common.IndexParam;
import io.milvus.v2.service.collection.request.AddFieldReq;
import io.milvus.v2.service.collection.request.CreateCollectionReq;
import io.milvus.v2.service.collection.request.DropCollectionReq;
import io.milvus.v2.service.collection.request.HasCollectionReq;
import io.milvus.v2.service.collection.request.LoadCollectionReq;
import io.milvus.v2.service.vector.request.DeleteReq;
import io.milvus.v2.service.vector.request.InsertReq;
import io.milvus.v2.service.vector.request.SearchReq;
import io.milvus.v2.service.vector.request.data.FloatVec;
import io.milvus.v2.service.vector.response.SearchResp;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Milvus 向量存储：集合按 chunk 维度建模，检索按 tenant_id 过滤。
 * 切换方式：ai.vector.store=milvus，并配置 ai.vector.milvus.uri。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "ai.vector.store", havingValue = "milvus")
public class MilvusVectorStore implements VectorStore {

    private static final String FIELD_ID = "id";
    private static final String FIELD_DOC_ID = "doc_id";
    private static final String FIELD_CHUNK_INDEX = "chunk_index";
    private static final String FIELD_FILE_NAME = "file_name";
    private static final String FIELD_SECTION = "section_title";
    private static final String FIELD_TEXT = "text";
    private static final String FIELD_TENANT = "tenant_id";
    private static final String FIELD_VECTOR = "vector";

    private final MilvusClientV2 client;
    private final String collectionName;

    public MilvusVectorStore(AiProperties properties, EmbeddingClient embeddingClient) {
        AiProperties.Milvus config = properties.getVector().getMilvus();
        this.collectionName = config.getCollection();
        ConnectConfig.ConnectConfigBuilder builder = ConnectConfig.builder().uri(config.getUri());
        if (config.getToken() != null && !config.getToken().isBlank()) {
            builder.token(config.getToken());
        }
        try {
            this.client = new MilvusClientV2(builder.build());
            ensureCollection(embeddingClient.dimension());
            log.info("Milvus 向量库已就绪：{}，集合 {}", config.getUri(), collectionName);
        } catch (Exception e) {
            throw new IllegalStateException("Milvus 连接或初始化失败，请检查 ai.vector.milvus.uri：" + e.getMessage(), e);
        }
    }

    private void ensureCollection(int dimension) {
        Boolean exists = client.hasCollection(HasCollectionReq.builder()
                .collectionName(collectionName).build());
        if (!Boolean.TRUE.equals(exists)) {
            createCollection(dimension);
        }
        client.loadCollection(LoadCollectionReq.builder().collectionName(collectionName).build());
    }

    private void createCollection(int dimension) {
        CreateCollectionReq.CollectionSchema schema = client.createSchema();
        schema.addField(AddFieldReq.builder().fieldName(FIELD_ID)
                .dataType(DataType.Int64).isPrimaryKey(true).autoID(false).build());
        schema.addField(AddFieldReq.builder().fieldName(FIELD_DOC_ID)
                .dataType(DataType.Int64).build());
        schema.addField(AddFieldReq.builder().fieldName(FIELD_CHUNK_INDEX)
                .dataType(DataType.Int64).build());
        schema.addField(AddFieldReq.builder().fieldName(FIELD_FILE_NAME)
                .dataType(DataType.VarChar).maxLength(512).build());
        schema.addField(AddFieldReq.builder().fieldName(FIELD_SECTION)
                .dataType(DataType.VarChar).maxLength(512).build());
        schema.addField(AddFieldReq.builder().fieldName(FIELD_TEXT)
                .dataType(DataType.VarChar).maxLength(8192).build());
        schema.addField(AddFieldReq.builder().fieldName(FIELD_TENANT)
                .dataType(DataType.VarChar).maxLength(64).build());
        schema.addField(AddFieldReq.builder().fieldName(FIELD_VECTOR)
                .dataType(DataType.FloatVector).dimension(dimension).build());

        IndexParam index = IndexParam.builder()
                .fieldName(FIELD_VECTOR)
                .indexType(IndexParam.IndexType.AUTOINDEX)
                .metricType(IndexParam.MetricType.COSINE)
                .build();

        client.createCollection(CreateCollectionReq.builder()
                .collectionName(collectionName)
                .collectionSchema(schema)
                .indexParams(List.of(index))
                .build());
        log.info("已创建 Milvus 集合 {}，向量维度 {}", collectionName, dimension);
    }

    @Override
    public void addAll(Collection<ChunkVector> vectors) {
        if (vectors == null || vectors.isEmpty()) {
            return;
        }
        List<JsonObject> batch = new ArrayList<>(vectors.size());
        for (ChunkVector vector : vectors) {
            batch.add(toJson(vector));
        }
        final int batchSize = 200;
        for (int start = 0; start < batch.size(); start += batchSize) {
            List<JsonObject> slice = batch.subList(start, Math.min(start + batchSize, batch.size()));
            client.insert(InsertReq.builder().collectionName(collectionName).data(slice).build());
        }
    }

    private JsonObject toJson(ChunkVector vector) {
        JsonObject object = new JsonObject();
        object.addProperty(FIELD_ID, vector.chunkId());
        object.addProperty(FIELD_DOC_ID, vector.docId());
        object.addProperty(FIELD_CHUNK_INDEX, vector.chunkIndex());
        object.addProperty(FIELD_FILE_NAME, nullSafe(vector.fileName(), 500));
        object.addProperty(FIELD_SECTION, nullSafe(vector.sectionTitle(), 500));
        object.addProperty(FIELD_TEXT, nullSafe(vector.text(), 8000));
        object.addProperty(FIELD_TENANT, nullSafe(vector.tenantId(), 60));
        JsonArray array = new JsonArray();
        if (vector.vector() != null) {
            for (float value : vector.vector()) {
                array.add(value);
            }
        }
        object.add(FIELD_VECTOR, array);
        return object;
    }

    @Override
    public void removeByDocId(Long docId) {
        if (docId == null) {
            return;
        }
        client.delete(DeleteReq.builder()
                .collectionName(collectionName)
                .filter(FIELD_DOC_ID + " == " + docId)
                .build());
    }

    @Override
    public void clear() {
        client.dropCollection(DropCollectionReq.builder().collectionName(collectionName).build());
        log.info("已删除 Milvus 集合 {}", collectionName);
    }

    @Override
    public int size() {
        // Milvus 场景不依赖全量扫描，文档数从 MySQL 统计
        return -1;
    }

    @Override
    public boolean supportsFullScan() {
        return false;
    }

    @Override
    public boolean persistent() {
        return true;
    }

    @Override
    public void removeByChunkIds(Collection<Long> chunkIds) {
        if (chunkIds == null || chunkIds.isEmpty()) {
            return;
        }
        for (Long chunkId : chunkIds) {
            client.delete(DeleteReq.builder()
                    .collectionName(collectionName)
                    .filter(FIELD_ID + " == " + chunkId)
                    .build());
        }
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
        String tenantExpr = tenantFilter(tenantId);
        if (tenantExpr == null) {
            return List.of();
        }
        String docExpr = docIdFilter(docIds);
        if (docExpr == null) {
            return List.of();
        }
        String filter = combineFilters(tenantExpr, docExpr);
        int limit = Math.max(1, Math.min(topK, 100));
        SearchReq.SearchReqBuilder builder = SearchReq.builder()
                .collectionName(collectionName)
                .annsField(FIELD_VECTOR)
                .metricType(IndexParam.MetricType.COSINE)
                .topK(limit)
                .outputFields(List.of(FIELD_DOC_ID, FIELD_CHUNK_INDEX, FIELD_FILE_NAME,
                        FIELD_SECTION, FIELD_TEXT, FIELD_TENANT))
                .data(List.of(new FloatVec(query)));
        if (!filter.isEmpty()) {
            builder.filter(filter);
        }
        SearchResp response = client.search(builder.build());
        List<SearchResp.SearchResult> results = response.getSearchResults().isEmpty()
                ? List.of() : response.getSearchResults().get(0);

        List<ScoredChunk> hits = new ArrayList<>(results.size());
        for (SearchResp.SearchResult result : results) {
            Map<String, Object> entity = result.getEntity();
            double score = result.getScore() == null ? 0D : result.getScore();
            if (score < minScore) {
                continue;
            }
            ChunkVector chunk = new ChunkVector(
                    parseLong(entity.get(FIELD_ID), parseLong(result.getId(), 0L)),
                    parseLong(entity.get(FIELD_DOC_ID), 0L),
                    (int) parseLong(entity.get(FIELD_CHUNK_INDEX), 0L),
                    stringValue(entity.get(FIELD_FILE_NAME)),
                    stringValue(entity.get(FIELD_SECTION)),
                    stringValue(entity.get(FIELD_TEXT)),
                    stringValue(entity.get(FIELD_TENANT)),
                    new float[0]);
            hits.add(new ScoredChunk(chunk, score));
        }
        return hits;
    }

    private static String docIdFilter(Collection<Long> docIds) {
        if (docIds == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder(FIELD_DOC_ID).append(" in [");
        int i = 0;
        for (Long docId : docIds) {
            if (i++ > 0) {
                builder.append(',');
            }
            builder.append(docId);
        }
        return builder.append(']').toString();
    }

    private static String combineFilters(String first, String second) {
        if (first.isEmpty()) {
            return second;
        }
        if (second.isEmpty()) {
            return first;
        }
        return "(" + first + ") and (" + second + ")";
    }

    private static String tenantFilter(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return "";
        }
        if (!tenantId.matches("[A-Za-z0-9_-]{1,64}")) {
            log.warn("非法租户标识，拒绝检索：{}", tenantId);
            return null;
        }
        return FIELD_TENANT + " == \"" + tenantId + "\"";
    }

    private static String nullSafe(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private static String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static long parseLong(Object value, long defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }
}
