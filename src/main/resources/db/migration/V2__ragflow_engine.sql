-- RAGFlow 引擎接入：本地只保留文档/切片的展示与权限元数据，
-- 真正的解析、切块、向量与全文索引都落在 RAGFlow（文档引擎 Infinity）。
ALTER TABLE document_doc ADD COLUMN ragflow_doc_id VARCHAR(64) DEFAULT NULL;
ALTER TABLE document_doc ADD COLUMN ragflow_dataset_id VARCHAR(64) DEFAULT NULL;
ALTER TABLE doc_chunk ADD COLUMN ragflow_chunk_id VARCHAR(64) DEFAULT NULL;

CREATE INDEX idx_doc_ragflow ON document_doc (ragflow_doc_id);
CREATE INDEX idx_chunk_ragflow ON doc_chunk (ragflow_chunk_id);
