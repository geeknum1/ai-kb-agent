# ai-kb-agent × RAGFlow v1.0.0（Infinity 文档引擎）本地部署说明

本项目已把知识库引擎从 **pgvector/Milvus** 切换为 **RAGFlow**，文档检索引擎使用 **Infinity**，
不再依赖 Elasticsearch（省内存、免 `vm.max_map_count` 调参）。
本文档记录本机（Docker Desktop / Windows）实际跑通的一套配置，可直接复现。

## 1. 目录结构

```
deploy/ragflow/
├── docker-compose.yml          # 官方编排（v1.0.0，Go 版）
├── docker-compose-base.yml     # 官方基础服务（infinity/mysql/minio/kvrocks/nats/tei）
├── docker-compose.local.yml    # 本机覆盖：镜像源、内存上限、TEI 启动参数
├── .env                        # 本机配置：DOC_ENGINE=infinity、端口、密码、TEI
├── service_conf.yaml.template  # 官方服务配置模板
├── entrypoint.sh               # 官方启动脚本
├── infinity_conf.toml          # Infinity 引擎配置
└── nginx/                      # 官方反代配置
```

数据与镜像都在 D 盘：Docker 数据盘 `D:\docker\DockerDesktopWSL\disk\docker_data.vhdx`，
Maven 仓库 `D:\dev\m2\repository`，临时目录约定 `D:\dev\tmp`。

## 2. 启动（6 个服务 + TEI 向量化）

```powershell
cd D:\project\ai-kb-agent\deploy\ragflow
docker compose -f docker-compose.yml -f docker-compose.local.yml --env-file .env up -d
docker compose -f docker-compose.yml -f docker-compose.local.yml ps
```

`COMPOSE_PROFILES=infinity,cpu,metadata-mysql,tei-cpu`，实际起 7 个容器：
`ragflow-cpu / infinity / mysql / minio / kvrocks / nats / tei-cpu`。

端口规划（避开 ai-kb-agent 已占用的 8080/3307/6379/5432）：

| 用途 | 宿主机端口 |
|---|---|
| RAGFlow Web UI | 18080 |
| RAGFlow HTTP API | 9380 |
| Admin Server | 9381 |
| Metadata MySQL | 3308 |
| MinIO / Console | 19000 / 19001 |
| Infinity Thrift / HTTP / PSQL | 23817 / 23820 / 5433 |
| Kvrocks / NATS | 16379 / 14222 |
| TEI 向量化服务 | 6380 |

内存上限（`docker-compose.local.yml`）：ragflow-cpu 3g、infinity 2g、mysql 1g、
minio 512m、kvrocks 512m、nats 256m、tei-cpu 5g。Docker VM 总配额 8.24GB，实测同时跑应用也够。

## 3. 向量化：Builtin 供应商 + TEI（关键）

RAGFlow v1.0.0 的 **Builtin** 供应商并不是进程内推理，而是转发到 `http://tei:80/embed`，
所以必须同时启动 `tei-cpu` 服务，否则上传文档报：

```
Tokenizer: tokenizer: encode title: Post "http://tei:80/embed": dial tcp: lookup tei: no such host
```

本机做法：

1. `.env` 里 `COMPOSE_PROFILES` 追加 `,tei-cpu`，并写：
   `TEI_IMAGE_CPU=infiniflow/text-embeddings-inference:cpu-1.8`、`TEI_MODEL=BAAI/bge-m3`、`TEI_PORT=6380`。
2. 该镜像 11GB，**已内置** `/data/BAAI/bge-m3`、`/data/BAAI/bge-small-en-v1.5`、
   `/data/Qwen/Qwen3-Embedding-0.6B`，不用从 HuggingFace 下载（`.env` 里的 `HF_ENDPOINT` 仅兜底）。
3. bge-m3 是 fp32，默认 16 个 tokenization worker + 16384 batch tokens 会撑爆 4G 上限，
   `docker-compose.local.yml` 覆盖为：
   `--tokenization-workers 2 --max-batch-tokens 2048 --max-client-batch-size 8`，稳定在约 3.9GB。
4. 注册供应商与模型（一次性，API Key 鉴权）：

```powershell
$h=@{ Authorization="Bearer <API-KEY>" }
Invoke-RestMethod -Uri http://127.0.0.1:9380/api/v1/providers -Method Put -Headers $h `
  -ContentType application/json -Body '{"provider_name":"Builtin"}'
$body = '{"instance_name":"builtin","model_info":[{"model_name":"BAAI/bge-m3","model_type":["embedding"],"max_tokens":8192}]}'
Invoke-RestMethod -Uri http://127.0.0.1:9380/api/v1/providers/Builtin/instances -Method Post -Headers $h `
  -ContentType application/json -Body $body
```

验证：`POST /api/v1/embeddings` 或直接 `POST http://127.0.0.1:6380/embed {"inputs":"你好"}`，
返回 1024 维向量即正常。

## 4. 创建 API Key 并接入应用

1. 注册普通租户账号（超管 `admin@ragflow.io` 的默认密码在 v1.0.0 里不生效，别浪费时间）：
   `POST /api/v1/users`，body `{nickname,email,password}`。
2. 登录拿 token：`POST /api/v1/auth/login`，**token 在响应头 `Authorization`**，不在 body。
3. 建 Key：`POST /api/v1/system/tokens`（需登录态），返回 `ragflow-xxx`。
   `GET` 同路径可列出，`DELETE /api/v1/system/tokens/:key` 删除。
4. 写入根目录 `.env`：`RAGFLOW_API_KEY=ragflow-xxx`，然后启动应用：

```powershell
cd D:\project\ai-kb-agent
docker compose -f docker-compose.yml -f docker-compose.local.yml `
               -f docker-compose.ragflow.yml --env-file .env up -d --build app
```

应用侧关键环境变量（`docker-compose.ragflow.yml`）：
`VECTOR_STORE=ragflow`、`RAGFLOW_BASE_URL=http://ragflow-cpu:9380`、
`RAGFLOW_EMBEDDING_MODEL=BAAI/bge-m3@Builtin`、`RAGFLOW_SIMILARITY_THRESHOLD=0.30`、
`RAGFLOW_VECTOR_WEIGHT=0.6`。pgvector 被移到 `legacy-pgvector` profile，默认不启动。

## 5. v1.0.0 与旧版 API 的差异（改客户端时踩过的坑）

| 场景 | v1.0.0 正确用法 | 旧版/错误用法（会 4xx/5xx） |
|---|---|---|
| 建数据集 | `parser_id` + `parse_type=1` | `chunk_method` → `extra inputs are not permitted` |
| 解析文档 | 上传后 `POST /datasets/{id}/chunks` body `{document_ids}` | 只上传不解析 → 永远 `UNSTART` |
| 文档状态 | `ingestion_status`（UNSTART/COMPLETED/FAILED）+ `progress` | `run` 字段已不存在 |
| 文档详情 | `GET /api/v1/documents/{id}` | `GET /datasets/{ds}/documents/{doc}` 是**下载原文** |
| 删除文档 | `DELETE /api/v1/documents/{id}` | `DELETE /datasets/{ds}/documents/{doc}` 404 |
| 改切片正文 | `PATCH .../chunks/{chunk_id}` | `PUT` 不支持；HttpURLConnection 也不支持 PATCH，需换 JDK HttpClient |
| 删切片 | `DELETE .../chunks` body `{doc_id, chunk_ids}` | 只传 `chunk_ids` 会缺 doc_id |
| 新增切片 | `POST .../chunks` body `{content}`，返回 `data.chunk.id` | — |
| 检索命中 id | 字段名 `chunk_id`（检索响应里则叫 `id`） | 只读 `id` 会拿不到切片主键 |

## 6. 验证结果（2026-12-06 本机实测）

| 环节 | 结果 |
|---|---|
| 文档入库 | 上传「差旅报销制度.txt」→ 5s 内 `READY`，`ragflow_doc_id`/`ragflow_dataset_id`/`ragflow_chunk_id` 均回写 |
| 检索问答 | 「一线城市出差住宿每晚最多报销多少钱？」→ 命中 `差旅报销制度.txt` chunk 0，score 0.65，答案「700 元」带来源编号 |
| 切片编辑 | 改正文后 RAGFlow 侧仍为 1 条切片、内容同步更新，不产生重复切片 |
| 切片停用 | 远端切片数 1 → 0，本地 `ragflow_chunk_id` 置空 |
| 切片启用 | 远端 0 → 1，回写新的 `ragflow_chunk_id`，检索可再次命中 |
| ACL 下推 | 传入不存在的 `document_ids` 时检索返回 0 条，越权切片不会被召回 |
| 引擎确认 | 启动日志 `Doc engine initialized {"type":"infinity"}`，全链路无 Elasticsearch |

## 7. 数据与回滚

- 切片正文、向量、全文索引都在 RAGFlow（Infinity）侧，本地 MySQL 只存
  `document_doc.ragflow_doc_id` / `doc_chunk.ragflow_chunk_id` 等映射与展示字段。
- **历史数据不会自动迁移**：切换前入库的 292 条切片没有 `ragflow_chunk_id`，
  启动日志会提示「当前知识库引擎负责文档解析，本地 292 条历史切片不会回灌」，
  需要重新上传原文档完成入库（或写一次性回灌脚本）。
- 回滚到 pgvector：`VECTOR_STORE=pgvector` 并 `--profile legacy-pgvector` 启动 pgvector 即可，
  旧代码路径与表结构未改动。
- 重置 RAGFlow：`docker compose ... down -v`（会清空 MySQL/MinIO/Infinity 数据卷）。

## 8. 已知边界

| 能力 | 说明 |
|---|---|
| 切片编辑 | 走 `PATCH` 让引擎重新向量化；切片被停用后重新启用走新增切片 |
| 一致性巡检 | RAGFlow 模式跳过（`VectorStore.ids()` 返回 null） |
| 全量扫描重排 | 不支持，改为依赖引擎召回 + 本地重排 |
| 检索阈值 | 换引擎后分数分布变化，`ai.ragflow.similarity-threshold` / `ai.min-score` 需用评测集重新标定 |
| 重排模型 | 仍用应用内本地 ONNX BGE-small（512 维）做父块语义重排，与 RAGFlow 的 bge-m3（1024 维）解耦，二者不共享向量 |
| 多租户 | 单个 API Key 对应一个 RAGFlow 租户，应用侧靠 `dataset` 命名（`aikb_{tenantId}_{kbId}`）与 `document_ids` 下推隔离 |
