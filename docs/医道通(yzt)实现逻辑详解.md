# 医道通（yzt）实现逻辑详解

> 版本：v1.0　编写日期：2026-12-12　代码来源：生产镜像 `yidaotong-backend:prod` 内 `app.jar`（CFR 反编译）+ 前端 `dist` 产物
> 说明：本文只描述代码里真实存在的实现，所有类名、方法名、参数值均可与线上代码对应；已知缺陷单独成章，不美化。

## 1. 系统定位与边界

医道通是一个「医院智能客服 + 预约挂号」应用：患者用一个对话框完成分导诊、查号源、预约挂号、取消预约和健康咨询。

它的边界很明确：

- **做**：自然语言理解、科室推荐、号源查询、预约与取消的落库、基于院内知识库的健康咨询。
- **不做**：不对接真实医院 HIS，号源与预约数据由系统自己维护（`schedule` / `appointment` 两张表），初始化时按科室生成 14 天排班。
- **形态**：单体后端（Spring Boot 3 + LangChain4j）+ 单页前端（Vue 3 + Element Plus），两个容器，一台机器。

## 2. 部署形态与请求链路

### 2.1 容器与端口

| 组件 | 镜像 | 端口 | 说明 |
| --- | --- | --- | --- |
| frontend | `yidaotong-frontend:prod` | 宿主 `8080` → 容器 `80` | nginx 托管 `dist` 静态资源，并把 `/api/` 反代到后端 |
| backend | `yidaotong-backend:prod` | 容器 `8090`（不对外） | Spring Boot，`mem_limit 900m`，JVM `-Xms192m -Xmx384m -XX:+UseSerialGC -XX:MaxDirectMemorySize=128m` |

两者在同一个 compose 网络 `yidaotong` 内，前端通过服务名 `backend:8090` 访问后端。

### 2.2 生产环境实际入口

生产机上 80 端口由 `ai-kb-nginx` 统一占用，医道通以子路径接入：

```
浏览器 /yidaotong/            → ai-kb-nginx → 172.17.0.1:8080/（前端 nginx）
浏览器 /yidaotong/api/xxx     → ai-kb-nginx → 172.17.0.1:8080/api/xxx
                                              → 前端 nginx 去掉 /api 前缀 → backend:8090/xxx
```

前端 nginx 的两条关键规则：

```nginx
location / { try_files $uri $uri/ /index.html; }          # SPA 刷新不 404
location /api/ {
    proxy_pass http://backend:8090/;                       # 去掉 /api 前缀
    proxy_buffering off; proxy_cache off;                   # 逐字流式，不能被攒包
    chunked_transfer_encoding on;
    proxy_read_timeout 300s; proxy_send_timeout 300s;
}
```

**为什么前端构建要固定 `base: '/yidaotong/'`**：生产上没有给医道通单独域名或端口，所有静态资源必须带前缀才能被 ai-kb-nginx 正确分流；不带前缀就会和知识库系统的 `/assets/` 撞车。

## 3. 代码结构与职责

| 包/类 | 职责 | 关键实现 |
| --- | --- | --- |
| `XiaozhiController` | 对外 HTTP 入口 | `/xiaozhi/chat`（SSE 文本流）、`/xiaozhi/memory/{id}`（DELETE 清记忆）、`/xiaozhi/health` |
| `XiaozhiAgent` | AI 服务声明式接口 | 只有一个方法 `TokenStream chat(@MemoryId Long, @UserMessage String)`，没有实现类 |
| `XiaozhiAgentConfig` | 组装 Agent | `AiServices.builder()` 绑定流式模型、记忆、工具、检索器、系统提示词 |
| `AiModelConfig` | 模型 Bean | 同时提供 `ChatModel`（同步）与 `StreamingChatModel`（流式），走 OpenAI 兼容协议接 DeepSeek |
| `RagConfig` | 检索链路 | 本地向量模型 + 内存向量库 + 检索器 + 启动时知识灌入 |
| `AppointmentTools` | 工具层（模型可调用） | `querySchedule` / `bookAppointment` / `cancelAppointment` 三个 `@Tool` |
| `ScheduleService(Impl)` | 号源领域逻辑 | 科室映射、日期归一化、余号查询、扣减与回补 |
| `AppointmentService(Impl)` | 预约领域逻辑 | 按「人+科室+日期+时段」查重 |
| `FileChatMemoryStore` | 会话记忆持久化 | 每个 memoryId 一个 JSON 文件 |
| `ScheduleDataInitializer` | 号源初始化 | 5 科室 × 14 天 × 医生排班，幂等插入 |
| `ChatForm` | 请求体 | `{ memoryId: Long, message: String }` |

另有 `Assistant`、`SeparateChatAssistant`、`DemoAssistantConfig`、`CalculatorTools`、`my-prompt-template.txt` 属于早期示例/脚手架，**未被生产链路引用**（`XiaozhiAgentConfig` 只注册了 `AppointmentTools`）。

## 4. 启动装配：Bean 之间怎么串起来

### 4.1 模型层

```java
@Bean public ChatModel chatModel() {               // 同步模型（当前链路未直接用）
    return OpenAiChatModel.builder().baseUrl(baseUrl).apiKey(apiKey)
        .modelName(modelName).temperature(temperature).timeout(...).build();
}
@Bean public StreamingChatModel streamingChatModel() {   // 对话链路用这个
    return OpenAiStreamingChatModel.builder()...build();
}
```

两个 Bean 分开的原因：LangChain4j 的 `TokenStream` 只能由 `StreamingChatModel` 产生，而同步能力（未来做摘要、做分类）需要 `ChatModel`。参数（`base-url`、`api-key`、`model`、`temperature=0.7`、`timeout=120s`）全部来自 `application.properties`，换模型不改代码。

### 4.2 Agent 组装

```java
@Bean
public XiaozhiAgent xiaozhiAgent(StreamingChatModel streamingChatModel,
        @Qualifier("xiaoZhichatMemoryProvider") ChatMemoryProvider memoryProvider,
        AppointmentTools appointmentTools, ContentRetriever contentRetriever,
        @Value("classpath:xiaozhi-prompt-template.txt") Resource promptResource) throws IOException {
    String prompt = new String(promptResource.getInputStream().readAllBytes(), UTF_8);
    return AiServices.builder(XiaozhiAgent.class)
        .streamingChatModel(streamingChatModel)
        .chatMemoryProvider(memoryProvider)
        .tools(appointmentTools)
        .contentRetriever(contentRetriever)
        .systemMessageProvider(memoryId -> prompt.replace("{{current_date}}", LocalDate.now().toString()))
        .build();
}
```

这一段是整套系统的核心装配，四个决策点：

1. **接口式 Agent**：`XiaozhiAgent` 是纯接口，`AiServices` 在运行时生成代理。好处是加能力靠改配置而不是改业务代码。
2. **系统提示词外部化**：放在 `classpath:xiaozhi-prompt-template.txt`，用 `{{current_date}}` 占位注入当天日期。医院改名、话术调整只需替换这个文本文件（本次「北京协和医院 → 正和医院」就是改它）。
3. **`systemMessageProvider` 每次调用都重新渲染**：日期不会因为服务跑了几天就停在启动那天。这是「明天/后天」能正确换算成具体日期的前提。
4. **记忆、工具、检索器一次性挂载**：三者都在 `AiServices` 层生效，控制器完全不需要感知 RAG 与工具的存在。

### 4.3 记忆提供者

```java
@Bean
public ChatMemoryProvider xiaoZhichatMemoryProvider(FileChatMemoryStore memoryStore,
        @Value("${app.memory.max-messages:20}") Integer maxMessages) {
    return memoryId -> MessageWindowChatMemory.builder()
        .id(memoryId).maxMessages(maxMessages).chatMemoryStore(memoryStore).build();
}
```

每个 `memoryId` 独立一份记忆，窗口 20 条。`ChatMemoryProvider` 是懒加载工厂：同一个 memoryId 反复请求会拿到同一份窗口对象，不同 memoryId 互不干扰。

## 5. RAG 链路

### 5.1 向量模型的选择与降级

```java
@Bean public EmbeddingModel embeddingModel() {
    try {
        BgeSmallZhV15EmbeddingModel model = new BgeSmallZhV15EmbeddingModel();   // ONNX 本地模型，512 维
        return model;
    } catch (Throwable e) {
        return new LocalHashEmbeddingModel(512);   // 兜底：纯哈希向量
    }
}
```

线上日志可验证走的是主路径：`已加载本地中文向量模型 bge-small-zh-v15，维度=512`。

**为什么用本地 ONNX 模型而不是调云端 embedding API**：

- 成本：知识库只有 6 篇文档，云端 embedding 按 token 计费不划算，且启动时灌入会反复调用。
- 延迟：本地推理不占网络往返，向量化在毫秒级。
- 可用性：模型服务挂了不影响客服，`LocalHashEmbeddingModel` 兜底保证「至少能跑」。

代价是语义精度不如大模型 embedding，所以用「只取 Top3 + 相似度阈值 0.55」把召回收紧，宁可检索不到让模型说「没查到」，也不给一段不相关的内容。

### 5.2 知识灌入

```java
Resource[] resources = resolver.getResources("classpath*:knowledge/*.md");
// 每篇：读 UTF-8 全量文本 → Document + metadata(file=文件名)
EmbeddingStoreIngestor.builder()
    .documentSplitter(DocumentSplitters.recursive(300, 30))   // 300 字一片，重叠 30
    .embeddingModel(embeddingModel).embeddingStore(embeddingStore).build();
ingestor.ingest(documents);
```

- 切片 300/30：中文 300 字覆盖一个完整小节，30 字重叠避免答案被切断在边界。
- `metadata.put("file", ...)`：保留来源文件名，便于回答时说明「依据哪份资料」。
- 存放在 `InMemoryEmbeddingStore`：重启即重建，6 篇文档的灌入在 1～2 秒内完成（线上日志：`知识库灌入完成，文档数=6`）。
- `app.rag.enabled=false` 可整体关闭检索（用于排查「是不是检索把答案带偏了」）。

### 5.3 检索器

```java
EmbeddingStoreContentRetriever.builder()
    .embeddingModel(embeddingModel).embeddingStore(embeddingStore)
    .maxResults(3).minScore(0.55).build();
```

`maxResults=3` 控制注入上下文长度；`minScore=0.55` 是「低于这个相似度就当没检索到」。参数都在 `application.properties`（`app.rag.max-results` / `app.rag.min-score`），调阈值不用改代码。

**为什么不做 rerank**：3 条候选、300 字一片，重排收益有限，却要多一个模型和一次调用；这个规模下用阈值过滤更划算。

## 6. 一次对话的完整时序

```
前端 chat.vue
  │ axios.post("/xiaozhi/chat", {memoryId, message}, {responseType:"text", onDownloadProgress})
  ▼
前端 nginx  /api/ → backend:8090/  （buffering off，边收边转）
  ▼
XiaozhiController.chat(ChatForm)
  │ 1) 参数校验：memoryId / message 为空 → 直接 send("请求参数不完整…") 并 complete
  │ 2) new ResponseBodyEmitter(0L)   ← 0 表示不设超时
  │ 3) tokenStream = xiaozhiAgent.chat(memoryId, message)
  │ 4) onPartialResponse(chunk -> emitter.send(chunk))     每个 token 立即下发
  │    onCompleteResponse(resp -> emitter.complete())
  │    onError(err -> emitter.send("[服务异常] …") + complete)
  │ 5) .start()   ← 真正触发模型调用（懒启动）
  ▼
LangChain4j 内部
  │ a) 取 MessageWindowChatMemory(memoryId, 20)
  │ b) chatMemoryStore.getMessages(memoryId)  ← 读 data/chat-memory/{id}.json
  │ c) systemMessageProvider 渲染 system（含当天日期）
  │ d) ContentRetriever 用用户问题检索 Top3 片段，拼进上下文
  │ e) 调 DeepSeek 流式接口，逐 token 回调
  │ f) 若模型返回 tool_call：
  │      反射调用 AppointmentTools 对应方法 → 结果作为 tool 消息回填 → 继续生成
  │ g) 生成结束：updateMessages 把本轮 user/assistant 消息写回 JSON
  ▼
前端 onDownloadProgress 累加 e.event.target.responseText → 逐字渲染
```

几个容易出问题的点，代码里是这么处理的：

- **懒启动**：`TokenStream.start()` 之前不会发起模型请求，可以先把 emitter 返回给容器，避免「模型还没开始响应，HTTP 已经超时」。
- **客户端断开的处理**：`onPartialResponse` 里 `send` 抛异常只打 debug 日志（「客户端可能已断开，停止推送」），不会让整轮对话崩掉；但注意它并不会真的中断模型调用，token 会继续消耗到本轮结束。
- **异常可见性**：`onError` 把 `[服务异常] xxx` 当作正常文本流下发，前端用户能看到；同时服务端记 error 日志。
- **超时**：`ResponseBodyEmitter(0)` 不超时，靠模型自身 120s 超时和 nginx 的 300s 读超时兜底。

## 7. 工具层：三个工具的真实实现

工具是「模型能做什么」的边界。三个方法都挂在 `AppointmentTools` 上，用 `@Tool(name=..., value=...)` 描述——这段中文描述就是模型选择工具的依据，写法比代码本身更影响效果。

### 7.1 querySchedule（查号源）

```java
@Tool(name="querySchedule", value="根据科室名称、预约日期(yyyy-MM-dd)、时段(上午或下午)、医生姓名(可空)查询真实号源…用户询问某天是否有号时必须先调用本工具，不要凭经验回答。")
public String querySchedule(Appointment appointment) {
    return scheduleService.describe(appointment);
}
```

`describe()` 做的事，按校验顺序：

1. 没给科室 → 「请先告诉我需要挂哪个科室」。
2. 科室不在映射表 → 「暂未收录【xx】的号源信息，目前可查询科室：…」，把可选科室清单直接给模型。
3. 日期归一化失败 → 「请提供预约日期，格式如 2026-12-13」（用 `LocalDate.now().plusDays(1)` 给示例）。
4. 时段不是上午/下午 → 让用户确认。
5. 查询 (科室, 日期, 时段, 医生可选)，条件为 `status=1 AND available_number>0`，按剩余号源降序。
6. 有结果 → 最多列 3 条「医生（职称），剩余 N 个号，挂号费 X 元」。
7. 无结果 → `suggestAlternative()` 汇总该科室最近 3 个「日期+时段」的余号，给出可替代方案。

**为什么返回的是拼好的自然语言而不是 JSON**：工具返回值直接进入模型上下文，结构化 JSON 会让模型花 token 去解析还可能解析错；预格式化文本既省 token 又能控制展示口径（例如永远只说前 3 条）。

科室映射是硬编码的 5 个：

```java
DEPARTMENTS.put("内分泌科", "200040878");
DEPARTMENTS.put("神经内科", "200040879");
DEPARTMENTS.put("骨科",     "200040880");
DEPARTMENTS.put("心血管内科","200040881");
DEPARTMENTS.put("儿科",     "200040882");
```

`depcodeOf()` 除精确匹配外还做双向包含匹配（「内分泌」→「内分泌科」），因为患者很少说全称。

### 7.2 bookAppointment（预约挂号）

```java
public String bookAppointment(Appointment appointment) {
    String missing = missingFields(appointment);                    // ① 必填校验
    if (missing != null) return "预约信息不完整，请先补充：" + missing;

    Schedule schedule = scheduleService.pickOne(                       // ② 选一条有余号的排班
        appointment.getDepartment(), appointment.getDate(),
        appointment.getTime(), appointment.getDoctorName());
    if (schedule == null) return describe(...) + " 预约失败，请更换日期、时段或医生。";

    appointment.setDoctorName(schedule.getDocname());                  // ③ 以排班为准回填医生
    Appointment exists = appointmentService.getOne(appointment);       // ④ 查重
    if (exists != null) return "该患者于 … 已有预约（预约号 …），无需重复预约。";

    appointment.setId(null);
    appointment.setScheduleId(schedule.getId());
    boolean saved = appointmentService.save(appointment);              // ⑤ 落预约
    if (!saved) return "预约写入失败，请稍后重试。";

    scheduleService.takeOne(schedule.getId());                         // ⑥ 扣号源
    return "预约成功。预约号：…，就诊人：…，科室：…，挂号费：… 元。";
}
```

**设计意图**：模型只负责把「张三、身份证、儿科、明天上午」这些自然语言抽成字段；所有业务判断（有没有号、是不是重复、扣减多少）都在服务层，模型无法绕过。

**这里有一个真实缺陷**（见第 10 章）：⑤⑥ 不是原子的，且 ⑥ 的返回值被忽略。

### 7.3 cancelAppointment（取消预约）

```java
// 必填：姓名、身份证号、科室、日期、时段，缺一不可
Appointment exists = appointmentService.getOne(appointment);
if (exists == null) return "未找到匹配的预约记录，请核对科室和预约时段后重试。";
appointmentService.removeById(exists.getId());
if (exists.getScheduleId() != null) scheduleService.releaseOne(exists.getScheduleId());
```

用「姓名+身份证+科室+日期+时段」定位记录而不是预约号，是因为患者记不住预约号，但记得自己什么时候看什么科；代价是必须五项全对，否则提示核对。

## 8. 号源的数据语义与并发控制

### 8.1 表结构

```sql
CREATE TABLE schedule (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  hoscode VARCHAR(32), depcode VARCHAR(32), title VARCHAR(32), docname VARCHAR(32),
  skill VARCHAR(255), work_date VARCHAR(16), work_time INT,
  reserved_number INT,     -- 总号源
  available_number INT,    -- 剩余号源
  amount VARCHAR(16), status INT, hos_schedule_id VARCHAR(32)
);
CREATE INDEX idx_schedule_query ON schedule(depcode, work_date, work_time);

CREATE TABLE appointment (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  username VARCHAR(32), id_card VARCHAR(32), department VARCHAR(64),
  appt_date VARCHAR(16), appt_time VARCHAR(16), doctor_name VARCHAR(32), schedule_id BIGINT
);
CREATE INDEX idx_appointment_unique ON appointment(username, id_card, department, appt_date, appt_time);
```

`work_time` 用 `0=上午 / 1=下午`；`status=1` 表示可约。

### 8.2 扣减与回补：用条件 UPDATE 做乐观锁

```java
// 扣减：只有 available_number > 0 才减，SQL 层保证不会减成负数
UPDATE schedule SET available_number = available_number - 1
WHERE id = #{id} AND available_number > 0;

// 回补：只有没超过总量才加，防止反复取消把余号刷爆
UPDATE schedule SET available_number = available_number + 1
WHERE id = #{id} AND available_number < reserved_number;
```

这两条是这套系统里最值得讲的设计：**不用 `SELECT ... FOR UPDATE`、不用分布式锁，靠一条带条件的 UPDATE 解决超卖**。数据库行锁保证同一行的并发更新串行化，条件保证不越界；`update` 返回行数即可判断成功与否。

### 8.3 号源初始化：为什么是幂等的

```java
for (DepartmentPlan d : DEPARTMENTS) {
    Long exists = scheduleMapper.selectCount(new LambdaQueryWrapper<Schedule>().eq(Schedule::getDepcode, d.depcode()));
    if (exists != null && exists > 0L) continue;      // 该科室已有数据就整块跳过
    for (int i = 0; i < 14; i++) {                     // 从今天起 14 天
        for (DoctorPlan doc : d.doctors()) {
            if (doc.oddDaysOnly() && i % 2 != 0) continue;   // 隔天出诊
            scheduleMapper.insert(build(d, doc, today.plusDays(i).toString()));
        }
    }
}
```

线上日志：`号源表已存在全部分科室数据，跳过初始化`。以「科室」为幂等粒度而不是「日期」，是为了让重启不会把已预约的号源重置——如果按天判断，昨天的排班过期后会重新插入一份新的，历史预约就指向了不存在的 schedule_id。

`hos_schedule_id` 用 `日期 + 时段 + 医生名` 拼接，是为了在没有真实 HIS 编号的情况下，给每条排班一个可读、可对账的业务主键。

## 9. 会话记忆：为什么是文件而不是 Redis

```java
public List<ChatMessage> getMessages(Object memoryId) {
    Path file = fileOf(memoryId);
    if (!Files.exists(file)) return new ArrayList<>();
    try { return ChatMessageDeserializer.messagesFromJson(Files.readString(file, UTF_8)); }
    catch (Exception e) { log.warn("读取会话记忆失败，按空记忆处理"); return new ArrayList<>(); }
}
public void updateMessages(Object memoryId, List<ChatMessage> messages) {
    Files.writeString(fileOf(memoryId), ChatMessageSerializer.messagesToJson(messages), UTF_8);
}
private Path fileOf(Object memoryId) {
    String name = String.valueOf(memoryId).replaceAll("[^0-9a-zA-Z_-]", "_");   // 防路径穿越
    return directory.resolve(name + ".json");
}
```

设计取舍：

- **不引入 Redis**：这套系统是单机、单实例，记忆量按会话数线性增长但每条只有 20 条消息；加一个中间件意味着多一个故障点和一份运维成本。
- **落盘而不是纯内存**：容器重启后用户回到会话还能接上，这一点对客服场景很关键（在线日志可见 `会话记忆目录：/app/./data/chat-memory`，目录通过 volume 挂到宿主 `./data`）。
- **读写异常降级**：读失败当空记忆、写失败只告警，保证「记忆坏了也不影响这一轮回答」。
- **文件名净化**：`replaceAll("[^0-9a-zA-Z_-]", "_")` 防止 memoryId 被构造出 `../` 之类路径。

代价：没有 TTL 清理，长期运行会累积大量小 JSON 文件（当前 5 个会话文件，规模可忽略；上万会话时需要补清理任务）。

## 10. 提示词工程：约束写在提示词里，兜底写在代码里

线上提示词（`xiaozhi-prompt-template.txt`）的结构，是按「模型容易犯的错」一条条写的：

| 提示词条目 | 要解决的问题 |
| --- | --- |
| 「你是一家名为“正和医院”的智能客服」 | 角色与机构口径统一，避免模型自称通用助手 |
| 「必须在第一次会话打招呼并介绍能力」 | 首轮体验一致，不靠前端写死欢迎语 |
| 「业务必须通过 querySchedule / bookAppointment / cancelAppointment 完成」 | 模型倾向于直接编答案，明确点名工具比泛泛说「用工具」有效 |
| 「缺参数先追问，不得自行编造姓名、身份证号、日期」 | 幻觉最危险的场景：编一个身份证号去挂号 |
| 「预约前必须复述科室、日期、时段、医生、就诊人，并等用户明确回复确认；禁止同一轮既复述又下单」 | 把「二次确认」做进对话协议，防止一句话误下单 |
| 「以工具返回为准，工具说未收录就如实告知」 | 号源是实时数据，不能让模型自由发挥 |
| 「不要声称已完成操作，除非工具返回成功」 | 工具失败时模型爱说「已为您预约成功」 |
| 「当前日期是 {{current_date}}，明天/后天据此换算」 | 相对时间必须落到具体日期才能查库 |

关键点：**提示词负责「让模型倾向于正确」，代码负责「保证错不了」**。比如提示词要求确认，`bookAppointment` 里仍然做必填校验和查重；提示词要求不编造号源，`describe()` 里仍然做科室白名单和阈值过滤。两层缺一不可——只有提示词会被绕过，只有代码体验会很硬。

## 11. 前端实现

- 技术栈：Vue 3 + Element Plus + axios，Vite 构建，单页无路由。
- 会话标识：`memoryId` 存在 `localStorage`，刷新页面继续同一会话；点「清空」时先 `DELETE /xiaozhi/memory/{id}` 清服务端记忆，再清本地消息列表。
- 流式渲染：不用 `EventSource`（它只支持 GET，而这里要 POST 带 body），改用 axios 的 `responseType: 'text'` + `onDownloadProgress` 读 `event.target.responseText` 累积渲染，等价于增量输出。
- 请求体：`{ memoryId, message }`，与后端 `ChatForm` 一一对应。

## 12. 关键设计取舍一览

| 问题 | 采用的方案 | 付出的代价 |
| --- | --- | --- |
| 模型要不要直接查库 | 工具层封装，模型只抽参数 | 工具描述写不好，模型就不会调用 |
| 号源超卖 | 条件 UPDATE（`available_number > 0`） | 无事务包裹时仍可能「预约成、扣减败」 |
| 会话记忆存哪 | 本地 JSON 文件 | 无 TTL、无横向扩展能力 |
| 知识库放哪 | 启动时灌入内存向量库 | 重启重建、不支持热更新 |
| 向量化用谁 | 本地 ONNX bge-small-zh | 精度不如大模型，需靠阈值兜底 |
| 实体校验放哪 | 提示词 + 服务层双重 | 提示词变长，token 成本上升 |
| 前端怎么流式 | axios onDownloadProgress | 不能复用 SSE 的自动重连 |
| 部署形态 | 双容器 + 子路径 | 前端 base 必须与 nginx 前缀严格一致 |

## 13. 已知缺陷与改进建议

以下问题在代码里真实存在，按影响排序。写在这里不是挑刺，是为了下次迭代有明确的起点。

### P0-1　预约与扣减不是原子的

`bookAppointment` 先 `save(appointment)`，再 `takeOne(scheduleId)`，两步之间没有事务，且 `takeOne` 的布尔返回值被丢弃。极端并发下会出现「预约记录已写入，但号源没扣成功」，表现为余号虚高、同一号被约两次。

改法（二选一）：

```java
// 方案 A：先扣号，扣成功再落预约（推荐，失败无脏数据）
if (!scheduleService.takeOne(scheduleId)) return "该号源已被约走，请重新查询。";
try { appointmentService.save(appointment); }
catch (Exception e) { scheduleService.releaseOne(scheduleId); throw e; }

// 方案 B：整段加事务，并把 takeOne 结果纳入回滚判断
@Transactional
public String book(...) { ... if (!takeOne(id)) throw new IllegalStateException("号源已抢完"); ... }
```

### P0-2　`idx_appointment_unique` 不是唯一索引

```sql
CREATE INDEX idx_appointment_unique ON appointment(username, id_card, department, appt_date, appt_time);
```

名字叫 unique，实际是普通索引，数据库层不做去重。查重完全依赖 `getOne()` + `save()` 这个「先查后插」的窗口，并发下会插出重复预约。

改法：改为 `CREATE UNIQUE INDEX`（H2 支持），并在插入时捕获唯一约束异常转成友好提示。

### P1-1　对话接口无鉴权，memoryId 可枚举

`/xiaozhi/chat` 没有任何认证，`memoryId` 是前端生成的数字，改一个数字就能读到别人的历史对话（`FileChatMemoryStore` 按 id 直接取文件）。同时接口可被匿名刷，直接消耗模型额度。

改法：接入统一登录态（或至少下发服务端签发的匿名 token），memoryId 与 token 绑定校验；网关层加限流。

### P1-2　模型密钥随 jar 分发

`application.properties` 里是明文 `app.ai.api-key`，并且被打进 `app.jar`。任何拿到镜像或 jar 的人都能取出密钥。

改法：改为环境变量注入（`${DEEPSEEK_API_KEY}`），compose 里通过 `env_file` 提供；轮换一次现有密钥。

### P2-1　CORS 全放开

`allowedOriginPatterns("*")` + 允许全部方法，生产上等于任意站点可调用。既然前端与后端同源（经 nginx 同域），可以直接删掉这段配置。

### P2-2　科室映射有两份

`ScheduleServiceImpl.DEPARTMENTS` 与 `ScheduleDataInitializer.DEPARTMENTS` 各维护一份科室与 depcode。新增科室要改两处，漏一处就出现「有号源但查不到」或「能查但没数据」。改法：抽成配置（`departments.yml`）或常量类。

### P2-3　RAG 与记忆都不可观测

没有检索命中率、没有工具调用成功率、没有会话量指标。当前只能靠日志。至少应加：每次请求的检索条数与最高分、工具调用名称与耗时、失败原因分布。

## 14. 附录：核心方法清单

| 类.方法 | 作用 | 关键参数 |
| --- | --- | --- |
| `XiaozhiController.chat` | SSE 对话入口 | `ChatForm{memoryId,message}` |
| `XiaozhiController.clearMemory` | 删除某会话记忆 | `memoryId` |
| `XiaozhiController.health` | 健康检查 | — |
| `XiaozhiAgent.chat` | 声明式对话 | `@MemoryId Long`, `@UserMessage String` |
| `XiaozhiAgentConfig.xiaozhiAgent` | 组装 Agent | prompt 模板、工具、检索器 |
| `RagConfig.knowledgeIngestor` | 启动灌库 | 切片 300/30 |
| `RagConfig.contentRetriever` | 构造检索器 | `maxResults=3`, `minScore=0.55` |
| `AppointmentTools.querySchedule` | 查号源 | 科室/日期/时段/医生 |
| `AppointmentTools.bookAppointment` | 预约 | 姓名+身份证+科室+日期+时段 |
| `AppointmentTools.cancelAppointment` | 取消 | 同上五项 |
| `ScheduleServiceImpl.describe` | 号源转自然语言 | — |
| `ScheduleServiceImpl.takeOne` | 条件扣减 | `available_number > 0` |
| `ScheduleServiceImpl.releaseOne` | 条件回补 | `available_number < reserved_number` |
| `ScheduleServiceImpl.depcodeOf` | 科室名→编码 | 精确+包含匹配 |
| `ScheduleServiceImpl.normalizeDate` | 日期归一化 | 中文/斜杠/点、两位年份补全 |
| `AppointmentServiceImpl.getOne` | 预约查重 | 五项组合 |
| `FileChatMemoryStore.getMessages/updateMessages/deleteMessages` | 记忆读写删 | 每会话一 JSON |
| `ScheduleDataInitializer.run` | 排班初始化 | 5 科室 × 14 天，按科室幂等 |

## 15. 附：实测数据（2026-12-12 生产）

| 指标 | 数值 |
| --- | --- |
| 首字返回（TTFB） | 0.34 s / 0.57 s / 0.70 s（三次） |
| 整轮耗时（短问） | 0.85 s / 1.11 s / 1.34 s |
| 知识库文档数 | 6 篇 |
| 向量维度和模型 | 512 维，bge-small-zh-v15（本地 ONNX） |
| 排班数据 | 单科室 28 条（14 天 × 2 位医生） |
| 后端常驻内存上限 | 容器 900 MB（JVM 堆 384 MB） |
| 部署 | 2 个容器，宿主 8080，公网经 80 端口 `/yidaotong/` |
