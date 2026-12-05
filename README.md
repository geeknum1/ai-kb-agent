# ai-kb-agent

企业私有知识库 RAG + 业务 Agent 助手。覆盖文档入库、检索问答与溯源、Agent 工具调用、权限隔离、熔断降级、Token 限额与全链路日志。

## 技术栈

- JDK 17、Spring Boot 3.5、MyBatis-Plus、MySQL 8
- LangChain4j 1.24（AiServices + 工具调用）
- OpenAI 兼容模型接口（默认 DeepSeek）
- PDFBox、Apache POI（DOC/DOCX/XLSX）、本地 RapidOCR（图片与扫描 PDF）、本地 ONNX Embedding（BGE-small-zh-v1.5，可切换 OpenAI 兼容接口）
- 向量存储可切换：PostgreSQL pgvector（默认）/ Milvus / 进程内
- JWT 登录鉴权（BCrypt 密码、角色与租户绑定）
- Redis 可选：多实例共享会话记忆与日额度计数

## 快速开始（本地）

1. 准备数据库：

```sql
CREATE DATABASE ai_kb DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'kb_user'@'localhost' IDENTIFIED BY 'kb123456';
GRANT ALL PRIVILEGES ON ai_kb.* TO 'kb_user'@'localhost';
```

2. 配置模型 Key（不要写进主配置）：

```yaml
# config/application-local.yml（已在 .gitignore 中忽略）
ai:
  api-key: sk-你的Key
```

默认激活 `local` profile。生产环境用环境变量：

```bash
export SPRING_PROFILES_ACTIVE=prod
export DEEPSEEK_API_KEY=sk-你的Key
```

3. 构建与启动：

```bash
mvn clean package -DskipTests
java -jar target/ai-kb-agent-0.0.1-SNAPSHOT.jar
```

服务地址 `http://127.0.0.1:8080`，建表脚本在启动时自动执行。

默认使用本地 ONNX 模型 `bge-small-zh-v1.5`（512 维）做向量化，模型随 Maven 依赖分发，首次启动会加载并解压原生库，无需外部 Key。切换方式见「向量化与向量库」。

首次启动且用户表为空时，会自动创建两个账号：

| 账号 | 默认密码 | 角色 | 租户 |
|---|---|---|---|
| `admin` | `admin123` | ADMIN | east |
| `demo` | `demo123` | USER | east |

生产环境用 `ADMIN_PASSWORD` / `DEMO_PASSWORD` 覆盖默认密码，或直接接入企业账号体系。

## 鉴权与共享状态（JWT + Redis）

除 `/api/ping` 与 `/api/auth/login` 外，所有 `/api/**` 接口都需要请求头 `Authorization: Bearer <token>`。用户身份与租户从令牌解析，接口不再接受客户端传入的 `userId` / `tenantId`。

```bash
# 登录获取令牌
curl -X POST http://127.0.0.1:8080/api/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username":"admin","password":"admin123"}'

# 携带令牌访问
curl http://127.0.0.1:8080/api/doc/list \
  -H "Authorization: Bearer <token>"
```

- 令牌默认 2 小时有效，配置项 `app.auth.expire-minutes`；签名密钥 `app.auth.jwt-secret`，生产必须用 `JWT_SECRET` 覆盖（至少 32 字节）。
- `/api/admin/**` 要求角色 `ADMIN`；同时保留 `app.admin-token` 方式，便于脚本调用。
- 默认 `app.state.store=memory`：会话记忆与额度计数在进程内，适合单机。
- 多实例部署改为 `app.state.store=redis`，并配置 `spring.data.redis.*`：会话记忆与额度计数写入 Redis，多个实例共享；额度校验用 Lua 原子自增，避免并发超发。

```bash
export STATE_STORE=redis
export REDIS_HOST=127.0.0.1
java -jar target/ai-kb-agent-0.0.1-SNAPSHOT.jar
```

## 健康检查

- `GET /actuator/health`：整体健康状态；默认只暴露 `health`、`info`
- `GET /actuator/health/liveness`、`GET /actuator/health/readiness`：容器存活/就绪探针
- `app.state.store=redis` 时，启动阶段会执行 Redis `PING`，连接失败直接启动失败并提示配置项，避免带病上线
- 运行时 Redis 不可用，`stateStore` 组件变为 DOWN，`/actuator/health` 返回 503
- `memory` 模式下 `stateStore` 直接 UP，不会因为未使用 Redis 而误报 DOWN
- 本地 `application-local.yml` 打开了 `show-details: always` 查看明细，生产保持默认 `never`

## Docker 部署

```bash
export DEEPSEEK_API_KEY=sk-你的Key
export JWT_SECRET=至少32字节的随机密钥
mvn clean package -DskipTests
docker compose up -d --build
```

compose 包含 MySQL、Redis 与应用，应用默认以 `STATE_STORE=redis` 运行。`ADMIN_TOKEN` 仍可用于管理接口的脚本调用。

## OCR（图片与扫描 PDF）

图片（png/jpg/jpeg/bmp/webp）与扫描版 PDF 通过本地 RapidOCR 服务识别，默认地址 `http://127.0.0.1:8089/ocr`。PDF 抽取文本少于 `ai.ocr.pdf-min-text-length` 时自动逐页渲染 OCR（最多 `pdf-max-pages` 页）。

```bash
pip install -r tools/ocr/requirements.txt
cd tools/ocr
python -m uvicorn ocr_server:app --host 127.0.0.1 --port 8089
```

关闭 OCR：`OCR_ENABLED=false` 或 `ai.ocr.enabled=false`；此时图片上传会返回明确错误，文本型文档不受影响。

## 向量化与向量库

### Embedding 模式

| `ai.embedding.mode` | 说明 |
|---|---|
| `onnx`（默认） | 本地 BGE-small-zh-v1.5，512 维，无需外部服务 |
| `local` | 本地哈希向量，仅用于离线演示，语义能力弱 |
| `openai` | OpenAI 兼容 Embedding 接口，需配置 `ai.embedding.base-url`、`api-key`、`model` |

### PostgreSQL + pgvector（默认）

compose 已内置 `pgvector/pgvector:pg16`，本地默认按 `VECTOR_STORE=pgvector` 运行：

```bash
docker compose up -d pgvector
```

首次启动会自动执行 `CREATE EXTENSION IF NOT EXISTS vector`，并创建 `ai_kb_chunks` 表与 `tenant_id` 索引；表结构为 `id`、`doc_id`、`chunk_index`、`file_name`、`section_title`、`content`、`tenant_id`、`embedding vector(512)`，检索使用余弦距离（`<=>`）并按租户过滤。

- 持久化表为空时，启动会从 MySQL 切片自动重建一次索引，切换向量库后无需重新上传文档。
- 切换 Embedding 模型或维度后需清空该表重建，否则维度不匹配。

### 切换到 Milvus

1. 启动 Milvus（etcd + MinIO + Milvus standalone）：

```bash
docker compose -f docker-compose.milvus.yml up -d
```

2. 应用以 Milvus 模式启动（本地运行，Milvus 在 19530 端口）：

```bash
java -jar target/ai-kb-agent-0.0.1-SNAPSHOT.jar \
  --ai.vector.store=milvus \
  --ai.vector.milvus.uri=http://127.0.0.1:19530
```

或使用环境变量：

```bash
export VECTOR_STORE=milvus
export MILVUS_URI=http://127.0.0.1:19530
```

3. Docker 一体化部署（应用与 Milvus 同一 compose 网络）：

```bash
docker compose -f docker-compose.yml -f docker-compose.milvus.yml up -d --build
```

说明：

- `pgvector` / `milvus` 为持久化存储，重启不会重建；`memory` 模式下应用启动时从 MySQL 读取切片并用当前 Embedding 模型重建索引。
- Milvus 集合默认 `ai_kb_chunks`，字段含 `doc_id`、`chunk_index`、`file_name`、`section_title`、`text`、`tenant_id`、`vector`，按 `tenant_id` 过滤检索。
- 切换 Embedding 模型或维度后，需删除旧集合（如 `DROP COLLECTION ai_kb_chunks`）再重新入库，否则维度不匹配。
- Milvus 模式下不做全量重排，采用 TopN 粗召回 + 本地重排；删除文档按 `doc_id` 删除对应向量。

## 主要接口

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/ping` | 健康检查（公开） |
| POST | `/api/auth/login` | 登录，返回 JWT 与用户信息（公开） |
| GET | `/api/auth/me` | 当前登录用户 |
| POST | `/api/doc/upload` | 上传文档，参数 `file`；上传者与租户取自令牌 |
| GET | `/api/doc/list` | 当前租户的文档列表与解析状态 |
| GET | `/api/doc/{id}/chunks` | 查看切片（含章节标题） |
| POST | `/api/doc/{id}/reparse` | 重新解析失败/需更新的文档 |
| DELETE | `/api/doc/{id}` | 删除文档并级联清理切片与向量 |
| POST | `/api/chat/ask` | RAG 问答：`question`、`sessionId`、`topK` |
| POST | `/api/chat/ask/stream` | RAG 流式问答（SSE） |
| POST | `/api/agent/chat` | Agent 对话：`message`、`sessionId` |
| POST | `/api/agent/chat/stream` | Agent 流式对话（SSE） |
| GET | `/api/admin/stats/today` | 当日调用次数、Token、估算费用（ADMIN） |
| GET | `/api/admin/quota?userId=demo` | 用户当日额度使用情况（ADMIN） |
| GET | `/api/admin/audit?action=LOGIN_SUCCESS&userId=admin&limit=50` | 审计日志查询（ADMIN） |

示例：

```bash
TOKEN=$(curl -s -X POST http://127.0.0.1:8080/api/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username":"admin","password":"admin123"}' | jq -r '.data.token')

curl -X POST http://127.0.0.1:8080/api/chat/ask \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer $TOKEN" \
  -d '{"question":"Milvus 默认端口是多少？"}'

curl -X POST http://127.0.0.1:8080/api/agent/chat \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer $TOKEN" \
  -d '{"message":"查一下单据 SO20240101001 的状态"}'
```

响应头返回 `X-Request-Id`，也可由调用方传入，用于串联一次请求的检索、工具与模型日志。

## 关键配置

| 配置 | 默认值 | 说明 |
|---|---|---|
| `ai.embedding.mode` | onnx | 向量化方式：onnx / local / openai |
| `ai.vector.store` | pgvector | 向量存储：pgvector / milvus / memory |
| `ai.vector.pgvector.url` | jdbc:postgresql://127.0.0.1:5432/ai_kb | pgvector 连接地址 |
| `ai.vector.pgvector.table` | ai_kb_chunks | pgvector 表名 |
| `ai.vector.milvus.uri` | http://127.0.0.1:19530 | Milvus 地址 |
| `ai.vector.milvus.collection` | ai_kb_chunks | Milvus 集合名 |
| `ai.protection.failure-threshold` | 5 | 连续失败多少次打开熔断 |
| `ai.protection.open-seconds` | 30 | 熔断持续时间 |
| `ai.quota.daily-request-limit` | 200 | 单用户每日请求上限 |
| `ai.quota.daily-token-limit` | 200000 | 单用户每日 Token 上限 |
| `ai.cost.prompt-per-1k` / `completion-per-1k` | 0.001 / 0.002 | 成本估算单价（元） |
| `ai.rag.top-k` / `min-score` | 5 / 0.2 | 重排后入 Prompt 条数与阈值 |
| `app.doc-parse.async` | true | 文档异步解析开关 |
| `app.admin-token` | 空 | 配置后 `/api/admin/**` 可凭 `X-Admin-Token` 调用 |
| `app.state.store` | memory | 共享状态：memory / redis |
| `app.auth.jwt-secret` | 开发密钥 | JWT 签名密钥（至少 32 字节），生产必须覆盖 |
| `app.auth.expire-minutes` | 120 | 令牌有效期（分钟） |
| `app.auth.admin-password` / `demo-password` | admin123 / demo123 | 首次初始化账号密码 |

## 已验证能力

- 语义切片、去重、同名覆盖、引用溯源与拒答
- 粗召回 + BM25/向量融合重排 + 阈值过滤
- 会话短期记忆、上下文预算裁剪与摘要
- Agent 工具调用（单据/规则/知识库）、多轮汇总、轮次上限
- 工具权限拦截、租户隔离、手机号脱敏、调用日志
- 模型超时/重试/熔断/降级
- Token 统计、日限额、成本估算与管理员统计
- requestId 全链路日志、文档异步解析与重试
- JWT 登录、角色鉴权、租户数据隔离；Redis 模式下会话与额度多实例共享
- 审计日志：登录成功/失败、管理查询、文档删除，可按动作与用户查询

## 已知限制

- 默认向量库为 PostgreSQL pgvector，需要 pgvector 已启动；无 PG 环境时可切回进程内（`ai.vector.store=memory`）。
- 默认 `STATE_STORE=memory`，会话记忆与额度计数不跨实例；多实例部署必须切换 Redis。
- 异步解析使用本地线程池，生产建议替换为 RabbitMQ（`DocumentParseService.submit` 改为发消息即可）。
- 图片与扫描 PDF 依赖本地 OCR 服务（RapidOCR），服务未启动时这两类文件无法入库，其他格式不受影响。
- 切换 Embedding 模型或维度后，pgvector 表 / Milvus 集合需删除重建；内存模式会自动重建。
- 当前未实现令牌主动吊销（登出仅清除客户端令牌）；如需强制下线，可在 Redis 维护黑名单。

## 检索与编排优化记录（2026-12）

命中链路的改动，按「先修口径、再改结构」的顺序落地：

- **打分口径统一**：进程内向量库改为真余弦（`dot/(|q|·|d|)`），与 pgvector、Milvus 的 cosine 口径一致，切换存储后 `min-score` 含义不再漂移。
- **词面分可迁移**：BM25 不再除以「本批最大值」，改为除以查询理论上界（tf 趋于无穷的得分之和），并且只统计候选集中出现过的词，避免自然语言问句里的碎片词稀释得分。
- **双路召回 RRF 融合**：向量与关键词两路结果按 `1/(60+rank)` 融合后取候选，候选池默认 50，解决两路分数量纲不同、互相压制的问题。
- **切分带上下文**：语义切分补段落级 overlap（从句子边界开始），标题按 `一级 > 二级` 拼成路径；向量化文本前置文件名与章节路径（仅影响 embedding，入库仍是原文）。
- **上下文组装**：相邻切片合并、同文档最多 2 块、超预算按句截断而不是整块丢弃。
- **评测口径**：`eval/rag_eval.py` 改为 chunk 级金标判定，新增 `chunk_recall_at_k`、`mrr`、`ndcg_at_k`、`context_precision`，避免「同文档任意切片都算命中」造成的虚高。

Agent 编排：

- **真流式**：`KbAgent.chatStream` 走 `OpenAiStreamingChatModel`，token 直接透传 SSE，不再整段生成完再按 12 字/25ms 假打字；工具调用明细在 `done` 事件返回。
- **上下文不再依赖 ThreadLocal**：`AgentContextHolder` / `ToolInvocationGuard` / `ToolCallRecorder` 全部按 memoryId 注册，工具通过 `@ToolMemoryId` 注入，流式与并行工具调用不会丢上下文。
- **提示词分层**：应用自定义 `systemPrompt` 只替换业务人设，平台级工具契约（轮次上限、写操作两阶段确认）始终追加，避免自定义提示词把安全约束整段冲掉。
- **写操作代码级授权**：`confirm=false` 预览签发 `previewToken`（含参数指纹、10 分钟 TTL、一次性消费），`confirm=true` 必须携带且参数一致才落库，模型无法靠「理解提示词」越权或重复建单。

回归方式：

```bash
mvn test -Dtest=ChunkerTest,LocalRerankerTest,PreviewTokenServiceTest
python eval/rag_eval.py run --mode retrieval --limit 30   # 先拿 recall@5 / MRR 基线
```

## 第二轮优化记录（2026-12-05）

本轮聚焦「换了运行环境就坏」和「失败原因看不懂」两类问题，全部已在容器内实际重跑验证。

- **存储路径容器化兼容**：`document_doc.storage_path` 改为只存文件名，解析时按 `app.upload-dir` 定位；历史数据里的宿主机绝对路径（`D:\...\uploads\x.pdf`）按文件名回落查找。修掉了 Linux 容器里反斜杠不是分隔符、整条路径被当成文件名的问题——修复前容器内「重新解析 / 删除」必然报文件不存在，修复后 FAILED 状态的 md 文档成功重解析入库 9 个切片。
- **解析失败原因可读化**：加密 PDF、压缩炸弹 xlsx、格式不支持等英文异常统一翻译成可操作中文（“PDF 已加密或带密码保护，请上传无密码版本后重新解析”）；业务校验信息（内容过短等）原样保留。
- **失败信息可清空**：`error_message` 改为 `FieldStrategy.ALWAYS` 更新，重新解析成功后不再残留上一次的红色错误提示。
- **工具错误契约显式化**：`AiServices` 显式配置 `toolArgumentsErrorHandler` 与 `toolExecutionErrorHandler`，模型参数不合法时把原因回给模型自我纠正，工具内部异常一律脱敏（不把路径、SQL、下游响应喂给模型），启动日志里的 ToolErrorHandlingNotice 警告消失。
- **业务语义与参数错误分离**：「未找到单据 / 未找到客户 / 需先建审批 / 证据不足」改抛 `BizException`，不再被统一包装成“参数不合法：未找到单据”，模型和用户看到的是可直接执行的提示。
- **检索候选同文去重**：融合后按文本哈希去重（入库阶段已按内容哈希跳过重复切片，这里是手动改切片、跨库导入等场景的兜底），并补充编号类提问（订单号、型号）自动上调词法权重。

当前检索基线（容器内，50 道可答题全量）：`chunk_recall@5=0.84`、`doc_recall@5=0.98`、`MRR=0.7287`、`nDCG@5=0.7557`、`context_precision=0.476`、平均检索 33ms。

### 本地 Docker 运行

本机 3306 被 MySQL80 服务占用时，用覆盖文件把容器 MySQL 映射到 3307，应用仍走 compose 网络：

```bash
docker compose -f docker-compose.yml -f docker-compose.local.yml up -d --build
docker compose -f docker-compose.yml -f docker-compose.local.yml down
```

迁移已有数据：`mysqldump ... ai_kb > dump.sql` 后在容器里 `mysql ai_kb < dump.sql`；pgvector 与 redis 直接复用原数据卷即可。

## 安卓原生客户端（2026-12-05）

`android/` 是**不套 WebView** 的原生客户端：单个 `Activity` + 纯代码构建 View（LinearLayout / ScrollView / EditText / 自绘气泡），网络层用 `HttpURLConnection` + `org.json`，不引 androidx、不引 OkHttp。配色直接对齐 `app.css` 的暖纸主题（底 `#faf7f0`、主强调 `#9e3b22`、圆角 18px、衬线标题）。

- 四个页面：知识问答（答案 + 来源切片、分数）、业务 Agent（答案 + 工具调用链、耗时）、知识库（文档列表状态 + 命中测试）、我的（用户资料、服务地址、退出登录）。
- 服务地址默认 `http://192.168.0.103:8080`，登录页与「我的」页都能改，手机和电脑在同一 Wi-Fi 即可。
- 构建不需要 Gradle：`cd android; powershell -ExecutionPolicy Bypass -File .\build-apk.ps1`，产物 `android\dist\ai-kb-agent.apk`（debug 签名，minSdk 24 / target 35）。
- 安装包同步发布在应用根路径：`http://<服务器地址>:8080/ai-kb-agent.apk`，手机浏览器直接下载安装（需允许「安装未知来源应用」）。
- 编译注意：`javac` 要用 `-classpath` 指向 `android.jar`；用 `-bootclasspath` 会因 android.jar 缺 `java.lang.invoke.LambdaMetafactory` 导致 Lambda 编译失败。

## 第三轮优化（2026-12-05）：父块扩展 + 语义重排

针对「文档召回了但正确切片进不了 top5、进 top5 的又常常上下文不全」这两类问题，做了两件事。

- **双粒度父块**（`ParentBlockService`）：切片仍是 400 字的检索单元，但重排打分用「同小节 ±1 片」的窄父块（≤700 字），提示词拼装用「同一级章节 ±2 片」的父块（≤1500 字）。一开始两者共用 1500 字的章级父块，`doc_recall@5` 反而从 0.98 掉到 0.92——拿整章算相似度会让长章节被过度偏好，拆成两种粒度后才同时拿到排序与上下文收益。
- **语义重排**（`SemanticReranker`，配置 `rag.rerank.provider=semantic`）：用同一套 BGE-small-zh 向量，在窄父块上重算查询相似度，与 BM25 词法分加权融合。父块向量在启动时后台批量预热（本库 1020 段 / 18s），查询时只做余弦，单次检索 38ms → 73ms。
- **批量推理**：`EmbeddingClient` 增加 `embedAll`，ONNX 实现走单次前向；逐条推理时重排会把单次检索拖到 300ms 以上。
- 重排候选数放开到 50（预热命中后成本可忽略），语义/词法权重调到 0.60/0.40。

基线对比（容器内 50 题，同一份金标）：

| 指标 | 优化前 | 优化后 |
| --- | --- | --- |
| chunk_recall@5 | 0.84 | 0.86 |
| doc_recall@5 | 0.98 | 0.96 |
| MRR | 0.7287 | 0.8050 |
| nDCG@5 | 0.7557 | 0.8191 |
| context_precision | 0.476 | 0.484 |
| 平均检索耗时 | 38ms | 73ms |

MRR 与 nDCG 的提升说明「正确答案排在第几位」明显变好；`doc_recall` 少 1 题属于 50 题样本的波动范围。端到端问答的提示词从 363 tokens 增到 778 tokens，来源仍是 5 条，但上下文完整度提升（原本单条 61 字的切片答不出「番茄炒蛋做法」）。

复现命令：

```bash
mvn -q test -Dtest=SemanticRerankerTest
python eval/rag_eval.py run --mode retrieval   # 环境变量见 README 前面的评测说明
```

## 第四轮优化（2026-12-05）：文档锚定，压 top5 噪声

上一轮 `MRR/nDCG` 拉起来了，但 `context_precision` 仍然偏低：50 题里有 22 题 top5 只有 1 条来自正确文档，其余 4 个槽位被别的文档占满（5 个槽位摊给 5 篇文档）。原因是 `docFocus` 只把整篇相关的文档整体上抬，并没有改变「一题一文档」场景下的槽位分配。

- **`PostRankPolicy.docAnchor(ranked, topK, quota, minGap)`**：给首位切片所在的「锚文档」保留 `quota` 个槽位，其余槽位按全局分数回填。`minGap` 是置信门槛——首位切片分必须比其它文档最高分高出该比例才锚定，否则视为「首篇只是偶然胜出」，保持全局排序。
- **纯锚定不可取**：先试了「只留锚文档」和「锚 + 次位文档聚合分门槛」，precision 冲到 0.818，但 `chunk_recall` 从 0.86 掉到 0.80——锚文档选错的题，正确切片（原本排 2~4 位）被挤出了窗口。配额 + 置信门槛才同时保住两者。
- 配置项：`doc-anchor-quota`（默认 4，0 或 ≥topK 关闭）、`doc-anchor-min-gap`（默认 0.08）；compose 里可通过 `DOC_ANCHOR_QUOTA` / `DOC_ANCHOR_MIN_GAP` 覆盖，便于 A/B。

参数扫描（同一份 50 题金标，还原后的库：34 篇语料 + 7 篇测试文档 / 1196 切片）：

| 配置 | chunk_recall | doc_recall | MRR | nDCG | context_precision |
| --- | --- | --- | --- | --- | --- |
| 仅锚文档（quota=topK） | 0.80 | 0.86 | 0.7517 | 0.7639 | **0.8180** |
| quota=3，无门槛 | 0.84 | 0.94 | 0.7667 | 0.7851 | 0.7147 |
| quota=4，无门槛 | 0.82 | 0.92 | 0.7617 | 0.7765 | 0.7427 |
| quota=4，gap=2% | 0.82 | 0.92 | 0.7700 | 0.7831 | 0.6827 |
| **quota=4，gap=8%（当前默认）** | **0.86** | **0.96** | **0.7850** | **0.8043** | **0.6747** |
| 关闭锚定（quota=0） | 0.86 | 0.96 | 0.7850 | 0.8043 | 0.6333 |

前四项是同一批实验里的中间态，取尾两行做前后对比：`context_precision` 0.6333 → 0.6747（+4.1pt），`chunk_recall`/`MRR`/`nDCG` 完全持平，检索耗时 47ms → 36ms（锚定后退回提示词的切片更集中，父块去重率高）。报告 `eval/report_20261205_204627.json`（前）与 `eval/report_20261205_204946.json`（后）。

### 本地测试环境注意

- 本轮重建镜像时曾出现 MySQL 里 22 篇评测语料被清空、只剩 12 篇种子文档的情况，用 `backups/mysql_ai_kb_dump.sql` 还原后 `TRUNCATE ai_kb_chunks` + 重启（`VectorIndexLoader` 会自动从 MySQL 重建向量）才恢复。重建镜像前建议先 `mysqldump` 一份，或确认 `mysql-data` 卷没有随容器重建而重置。
- 评测前务必等日志出现「父块向量预热完成」：1196 切片的库预热约 20s，预热未完成时延迟和指标都会失真。

## 第五轮优化（2026-12-05）：合规语料入库 + 表格感知切片

早期语料是扫描件 OCR 结果（C 语言题海、英文简历），字词噪声大、代码块被切散，指标已经压不动。这一轮换成 10 篇结构化合规语料（`eval/corpus_clean/`，虚构「云枢科技」），重新分片入库后重做金标。

### 切片器修复

原来 `semanticChunk` 把「连续多行」当一个段落，段落超过 `chunk-size` 就走 `fixedChunk` 定长硬切，于是 Markdown 表格被从行中间截断（实测出现以「，可申请提额 | | 40001 …」开头的切片，列含义全丢）。

现在改为：

- 超长段落若**单行不超长**，按行切分（表格行、编号步骤不跨片）；
- 表格被切开时把表头（含分隔行）带到续块，续片仍然「看得懂列含义」；
- 只有单行本身超过 `chunk-size`（长代码行、无换行长文本）才退回定长硬切。

全库重切后切片数 244 → 292。

### 指标（30 题可答 + 10 题不可答，topK=5）

| 指标 | 修复前 | 修复后 |
| --- | --- | --- |
| chunk_recall@5 | 0.9333 | **0.9667** |
| MRR | 0.8833 | **0.9000** |
| nDCG@5 | 0.8964 | **0.9175** |
| context_precision | 0.8172 | **0.8611** |
| 平均检索耗时 | 67ms | 72ms |

端到端：`keyword_coverage 0.95`、`refusal_accuracy 1.00`、`false_refusal_rate 0.00`、`overall_accuracy 0.95`、平均 806 prompt tokens。10 道不可答题全部正确拒答，30 道可答题没有一例误拒。

剩下 1 道错题是近重复制度文档造成的固有歧义（两家公司的退款条款措辞几乎一致，提问未给公司名），详见 `eval/corpus_clean/README.md`。

金标用「问题 + 锚点原文」生成（`eval/build_clean_dataset.py`），换切片参数后只需重跑脚本，不用手改 chunk_id。
