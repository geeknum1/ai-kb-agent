# 企业级 AI 应用落地实战：私有知识库 RAG \+ 业务 Agent 从0到1分步手册（Java 方向，30 天）

# 开始之前：项目定义与全程路线图

本手册面向有 Java 后端基础、想转型 **AI 应用落地工程师** 的开发者，用 30 天（每天 1—2 小时）从零做出一套**可写进简历、能对标企业上线标准**的项目：企业私有知识库智能问答 \+ 业务 Agent 助手。不做只跑通对话的玩具 Demo，重点解决企业真实痛点：**幻觉、召回不准、工具调用、权限隔离、成本管控、稳定性与可观测**。

## 固定项目目标（全手册统一，不要中途换题）

项目代号 **ai\-kb\-agent**，最终成品包含以下能力，每一条都要能在本地或服务器上实际演示：

|能力模块|具体要求（验收口径）|
|---|---|
|私有知识库 RAG|上传企业文档（txt/md/pdf 文本），切片、向量化、入库；提问时先检索知识库再回答，回答标注文档来源|
|Agent 工具调用|AI 能自主判断是否调用业务工具（查数据、查规则、检索内部信息），支持多轮调用并汇总结果|
|会话与权限|按用户隔离会话历史；知识库按用户/部门做基础权限隔离|
|稳定性治理|大模型调用有超时、重试、熔断、降级；异常场景有兜底回答，不直接把堆栈抛给用户|
|成本与可观测|统计每次调用的 Token 用量；按人/按天限额；全链路日志带请求 ID，可追溯一次问答经过了哪些步骤|
|可部署交付|提供 Docker Compose 一键拉起依赖与应用；代码结构整洁、README 可复现，能上传 Git 仓库|

面试区分度：普通选手只会「调一次大模型 API 出对话」；落地工程师要能讲清检索链路、幻觉治理、成本与稳定性怎么做。本手册每阶段都给了可直接复用的面试话术要点。

## 技术栈定型与版本基线

直接采用下面这套组合，不要中途纠结选型。AI 框架迭代很快，**具体小版本以 Maven 中央仓库与官方文档为准**，本表给的是兼容基线。

|类别|选型|说明 / 基线版本|
|---|---|---|
|运行环境|JDK 17、Maven 3\.9、Git|JDK 17 LTS，与 Spring Boot 3\.5 兼容|
|后端框架|Spring Boot 3\.5\.x|稳定主线，对齐 Spring AI 1\.1\.x|
|AI 框架|Spring AI 1\.1\.x \+ LangChain4j 1\.17\.x|Spring AI 负责模型抽象与向量库集成；LangChain4j 负责 AiServices 与工具调用|
|关系数据库|MySQL 8\.0|存用户、会话、文档元数据、调用记录|
|缓存|Redis 7|会话缓存、限额计数、热点检索结果|
|向量库|Milvus 2\.6（standalone）|企业主流向量库，端口 19530|
|消息队列|RabbitMQ 3|第 4 阶段做文档异步解析|
|大模型|OpenAI 兼容接口（DeepSeek / 通义千问 / Kimi 任选其一）|含对话模型与 Embedding 模型；在配置里填 base\-url、api\-key、模型名|
|部署|Docker \+ Docker Compose|本地与服务器同一套 compose 编排|

## 全程路线图（4 阶段 30 天，每阶段有过关标准）

|阶段|时间|目标|过关标准|
|---|---|---|---|
|准备与骨架|第 1—2 天|装好环境、拉起依赖、搭好工程骨架并跑通健康检查|应用启动成功，能连 MySQL/Redis/Milvus，拿到模型连通性响应|
|阶段一：最小 RAG|第 3—5 天|文档上传→切片→向量化入库→提问检索→拼 Prompt→出回答|用本地知识问答，答案来自知识库而非模型瞎编|
|阶段二：RAG 优化|第 6—15 天|多切片策略、清洗去重、阈值\+TopK\+Rerank、记忆、引用溯源、幻觉治理、增量更新|召回更准、回答带来源、知识库外问题被拒答|
|阶段三：Agent|第 16—23 天|AiServices 接入、自定义业务工具、多轮调用、权限拦截与调用日志、会话隔离|Agent 能自主调工具完成一个真实业务查询任务|
|阶段四：生产级|第 24—30 天|熔断降级重试、Token 统计与限额、全链路日志、多租户隔离、异步解析、Compose 部署、安全兜底|异常可降级、成本可统计、隔离到位、compose 一键拉起|

节奏建议：每天先看当日「目标」，按步骤做完再打勾；卡住时先用第 8\.2 节提示词把报错交给 AI 分析，不要死磕。代码尽量自己敲一遍，看懂每一层在做什么，而不是直接复制粘贴。

# 环境准备（第 1 天）

## 软件安装总清单

|软件|用途|校验命令|
|---|---|---|
|JDK 17|Java 运行与编译|java \-version 显示 17|
|Maven 3\.9|依赖管理与打包|mvn \-v|
|Git|版本管理|git \-\-version|
|IDE（IntelliJ IDEA 社区版）|主力开发与 AI 编程插件|能打开 Maven 工程|
|Docker Desktop / Docker Engine \+ Compose|拉起 MySQL、Redis、Milvus、RabbitMQ|docker \-\-version；docker compose version|
|大模型 API Key|对话与 Embedding 调用|在服务商控制台能创建 Key 并看到额度|

## 安装 JDK 17、Maven、Git 与 IDE

1. 安装 JDK 17（Windows 用安装包，Linux 用包管理器或 sdkman），配置 JAVA\_HOME 与 PATH。

2. 安装 Maven 3\.9，配置阿里云镜像加速（settings\.xml 的 mirrors 节点）。

3. 安装 Git，配置用户名与邮箱：

```bash
git config --global user.name "你的名字"
git config --global user.email "你的邮箱"
```

1. 安装 IntelliJ IDEA 社区版，在插件市场装好 AI 编程插件（Copilot / Codex 类任选一个你已有订阅的），后续写代码与排错主要靠它辅助。

## 安装 Docker 与 Compose

1. Windows/macOS 装 Docker Desktop；Linux 装 Docker Engine 并启用 Compose 插件。

2. 启动后在终端校验：

```bash
docker --version
docker compose version
docker run hello-world
```

过关：hello\-world 容器正常输出欢迎信息。国内拉镜像慢时，在 Docker 配置里加国内镜像加速器。

## 用 Compose 拉起 MySQL / Redis / Milvus

1. 在工作目录新建 docker\-compose\.yml，按下表编排（RabbitMQ 留到第 4 阶段再加）：

```yaml
services:
  mysql:
    image: mysql:8.0
    container_name: ai-kb-mysql
    environment:
      MYSQL_ROOT_PASSWORD: root123
      MYSQL_DATABASE: ai_kb
      MYSQL_USER: kb_user
      MYSQL_PASSWORD: kb123456
    ports:
      - "3306:3306"
    volumes:
      - mysql-data:/var/lib/mysql
  redis:
    image: redis:7
    container_name: ai-kb-redis
    ports:
      - "6379:6379"
  milvus:
    image: milvusdb/milvus:v2.6.26
    container_name: ai-kb-milvus
    command: ["milvus", "run", "standalone"]
    ports:
      - "19530:19530"
      - "9091:9091"
    volumes:
      - milvus-data:/var/lib/milvus
volumes:
  mysql-data:
  milvus-data:
```

1. 启动并查看状态：

```bash
docker compose up -d
docker compose ps
```

Milvus standalone 官方推荐用仓库里的 compose 文件（含 etcd、MinIO 配套）。若上面精简版启动报组件缺失，按 Milvus 官方文档下载对应版本的 milvus\-standalone\-docker\-compose\.yml 替换即可，端口仍用 19530。

## 申请大模型 API（OpenAI 兼容）

1. 任选一家支持 OpenAI 兼容协议的服务商（DeepSeek、通义千问、Kimi、智谱等），注册并创建 API Key。

2. 记录三样东西：**base\-url**（接口地址）、**api\-key**、**对话模型名**；同时确认该服务商提供的 **Embedding 模型名**。

3. 先用服务商官网的在线调试或 curl 发一条测试消息，确认 Key 有额度、能通。

```bash
curl https://你的base-url/chat/completions \
  -H "Authorization: Bearer 你的Key" \
  -H "Content-Type: application/json" \
  -d '{"model":"你的对话模型名","messages":[{"role":"user","content":"你好"}]}'
```

## 环境自检清单（全部打勾才进入第 2 天）

* [ ] java \-version 为 17，mvn \-v、git \-\-version 正常

* [ ] docker compose ps 中 MySQL、Redis、Milvus 状态为 running

* [ ] 能连上 MySQL（库名 ai\_kb）、Redis、Milvus 19530

* [ ] 大模型 Key 自测返回了正常回答，已记下 base\-url / 对话模型 / Embedding 模型

* [ ] IDE 能打开空 Maven 工程，AI 编程插件可用

# 项目骨架与工程规范（第 2 天）

## 创建 Spring Boot 工程与目录结构

1. 用 IDEA 的 Spring Initializr 或 start\.spring\.io 生成工程：Group 填 com\.example，Artifact 填 ai\-kb\-agent，Java 17，Spring Boot 3\.5\.x。

2. 按下面结构建包与目录（先建空目录，后续章节往里填类）：

```text
ai-kb-agent
├── pom.xml
├── src/main/resources
│   ├── application.yml
│   └── application-dev.yml
└── src/main/java/com/example/aikb
    ├── AiKbAgentApplication.java
    ├── common          // 统一返回、异常、全局处理
    ├── config          // 配置类、Bean 装配
    ├── controller      // 接口层
    ├── service         // 业务层
    ├── model
    │   ├── entity      // 数据库实体
    │   └── dto        // 入参出参
    ├── rag             // 文档、切片、向量化、检索
    ├── agent           // 智能体与工具
    └── infra           // 大模型客户端、Token 统计等基础设施
```

## pom 依赖基线

在 pom\.xml 引入 Web、校验、MyBatis\-Plus、MySQL、Redis、Milvus SDK、Spring AI、LangChain4j。下面是骨架，**具体坐标与版本以官方 BOM 为准**，可让 AI 按当前版本补全缺失的 artifact。

```xml
<properties>
  <java.version>17</java.version>
  <spring-boot.version>3.5.x</spring-boot.version>
  <spring-ai.version>1.1.x</spring-ai.version>
  <langchain4j.version>1.17.x</langchain4j.version>
</properties>

<dependencies>
  <dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-web</artifactId>
  </dependency>
  <dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-validation</artifactId>
  </dependency>
  <dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-data-redis</artifactId>
  </dependency>
  <!-- MyBatis-Plus、MySQL 驱动 -->
  <!-- Milvus SDK -->
  <!-- Spring AI OpenAI 兼容 starter、Milvus 向量库 -->
  <!-- LangChain4j BOM、open-ai 集成、milvus 集成 -->
</dependencies>
```

让 AI 补全时的提示词：「基于 Spring Boot 3\.5、JDK17，给出 Spring AI 1\.1\.x 与 LangChain4j 1\.17\.x 接入 OpenAI 兼容模型（对话\+Embedding）和 Milvus 向量库所需的完整 Maven 坐标与版本管理，注意 BOM 导入方式。」

## application\.yml 多环境配置

敏感信息（Key、密码）放 dev 环境，不提交到 Git；application\.yml 只放公共配置与环境切换。

```yaml
spring:
  profiles:
    active: dev
  datasource:
    url: jdbc:mysql://127.0.0.1:3306/ai_kb?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false
    username: kb_user
    password: kb123456
  data:
    redis:
      host: 127.0.0.1
      port: 6379

milvus:
  host: 127.0.0.1
  port: 19530

ai:
  base-url: 你的模型服务商地址
  api-key: 你的Key
  chat-model: 你的对话模型名
  embedding-model: 你的Embedding模型名
  timeout-seconds: 30
```

## 统一返回、异常与全局配置

1. common 包建统一返回体 Result\<T\>：code、message、data。

2. 建业务异常 BizException 与全局异常处理器 GlobalExceptionHandler，把异常转成统一 Result，避免直接向前端抛堆栈。

3. 建跨域配置（本地联调用），生产环境再收敛。

```java
public class Result<T> {
    private int code;
    private String message;
    private T data;

    public static <T> Result<T> ok(T data) {
        Result<T> r = new Result<>();
        r.code = 200;
        r.message = "ok";
        r.data = data;
        return r;
    }

    public static <T> Result<T> fail(String message) {
        Result<T> r = new Result<>();
        r.code = 500;
        r.message = message;
        return r;
    }
}
```

## 首次启动与连通性测试

1. 启动 AiKbAgentApplication，确认无端口冲突、无启动报错。

2. 写一个健康检查接口 /api/ping 返回 Result\.ok\("pong"\)，浏览器或 curl 访问确认。

3. 分别写小工具类测试能连上 MySQL、Redis、Milvus；连不上先查容器状态与端口。

* [ ] 应用启动成功，/api/ping 返回 pong

* [ ] MySQL、Redis、Milvus 连通性测试全部通过

# 阶段一：最小可用 RAG 跑通（第 3—5 天）

本阶段目标：把「文档上传 → 切片 → 向量化入库 → 提问检索 → 拼 Prompt → 大模型回答」这条主链路跑通。先不追求召回质量，第 2 阶段再优化。

## 第 3 天：文档上传与文本解析

1. 建文档实体 DocumentDoc：id、文件名、文件类型、上传人、状态、创建时间；表存 MySQL。

2. 建上传接口 /api/doc/upload：接收文件，存到本地 uploads 目录，记录元数据。

3. 写解析器：txt/md 直接读文本；pdf 用文本抽取库提取文字。先支持纯文本与 Markdown，pdf 作为扩展。

4. 解析后得到纯文本字符串，交给下一步切片。

先把文档内容打印出来确认无乱码、无空行堆叠，再进入切片。编码统一 UTF\-8。

## 第 4 天：固定长度切片 \+ 向量化入库

1. 写切片器 Chunker：按固定字符长度切片（建议 300—500 字），相邻切片保留 50—100 字重叠，避免一句话被切断。

2. 每个切片生成一条 Chunk：id、docId、序号、文本、来源文件名。

3. 调用 Embedding 模型把切片文本转成向量；写入 Milvus，向量字段与原始文本、docId、来源一起存。

4. 入库后在 Milvus 里确认向量条数与切片数一致。

```java
public List<String> chunk(String text, int size, int overlap) {
    List<String> chunks = new ArrayList<>();
    int start = 0;
    while (start < text.length()) {
        int end = Math.min(start + size, text.length());
        chunks.add(text.substring(start, end));
        start = end - overlap;
        if (start <= 0) break;
    }
    return chunks;
}
```

## 第 5 天：提问检索 → 拼 Prompt → 调用大模型

1. 用户提问先做 Embedding，到 Milvus 做相似度检索，取回 TopK（先取 5）最相关切片。

2. 拼装 Prompt：系统提示限定「只根据下面的资料回答，资料里没有就说不知道」；把检索到的切片作为上下文，用户问题放在最后。

3. 调用对话模型生成回答，返回给前端；同时把引用的来源文件名一并返回。

```text
系统：你是企业知识库助手，只能依据提供的资料回答；资料中没有依据时，明确回答“知识库中未找到相关信息”，不要编造。
资料：
{检索到的切片1}
{检索到的切片2}
……
用户问题：{用户提问}
```

## 统一大模型调用封装（超时 / 重试 / 异常）

1. 在 infra 包封装 LlmClient：对外暴露 chat\(question, context\) 与 embedding\(text\) 两个方法。

2. 设置超时时间（读取配置 timeout\-seconds）；对网络抖动做有限次重试（建议 2 次）；调用失败抛 BizException，由全局处理兜底。

3. 把模型 base\-url、Key、模型名从配置注入，不在代码里硬编码。

## 阶段一验收与报错速查

* [ ] 上传一份本地知识文档，能看到切片入库、Milvus 向量条数正确

* [ ] 问文档里明确写过的问题，答案与文档一致；问文档外的问题，模型按提示拒答

* [ ] 大模型超时/报错时，接口返回统一错误信息，不抛堆栈

|常见报错|排查方向|
|---|---|
|Embedding 维度与 Milvus 集合不一致|换过 Embedding 模型后维度变了，需重建集合；确认集合维度与模型输出维度一致|
|检索返回空 / 不相关|先看切片文本是否正常；TopK 是否太小；相似度阈值是否过高（本阶段先不设阈值）|
|模型返回 401 / 403|检查 api\-key、base\-url、模型名是否填对，账户是否有额度|
|连接 Milvus 超时|确认容器 running、19530 端口映射正常、host 不是容器内地址|

# 阶段二：企业级 RAG 优化（第 6—15 天）

本阶段是 Demo 选手和落地工程师的分水岭。围绕「召回更准、回答可溯源、可控幻觉、文档可维护」四件事迭代，每完成一项就在验收清单打勾。

## 第 6—7 天：切片策略二（语义 / 标题层级）

1. 在固定长度切片之外，补一种**按标题/段落切分**策略：识别 Markdown 标题、空行、句号边界，优先在自然语义边界切分，再按长度上限二次拆分。

2. 切片保留元信息：所属文档、章节标题、切片序号，便于溯源时展示「来自哪份文档哪一节」。

3. 对比两种策略在同一批文档上的召回效果，记录哪种更适合你的知识库。

原则：宁可切片带上完整上下文，也不要把一句完整的业务规则切到两半。切片质量直接决定检索上限。

## 第 8 天：去重、过滤与脏数据清洗

1. 入库前清洗：去除多余空白、特殊符号、重复空行；剔除过短（如少于 20 字）的无效片段。

2. 文本去重：对相同或高度相似的切片只保留一份，避免同一内容反复占用召回名额。

3. 文档级去重：同一文件重复上传时，先清掉旧文档的切片再重新入库。

## 第 9—10 天：相似度阈值 \+ TopK 召回 \+ Rerank 重排序

1. 检索分两步：先粗召回 TopK（如 10—20 条），再用重排序模型（Rerank）对候选打分，取前 3—5 条进 Prompt。

2. 设置相似度/得分阈值：低于阈值的切片直接丢弃，不进上下文，避免硬凑资料。

3. 把 TopK、阈值、Rerank 模型名做成配置项，方便在不同知识库上调参。

```text
提问 → Embedding → Milvus 粗召回 TopN=15 → Rerank 重排 → 阈值过滤 → 取 TopK=4 进 Prompt
```

面试要点：先讲「粗召回保证覆盖面，重排序保证精度」，再讲阈值如何挡住不相关内容；这比只说「向量相似度搜索」更能体现工程经验。

## 第 11—12 天：上下文窗口与历史对话记忆

1. 控制上下文长度：检索切片 \+ 历史消息 \+ 系统提示的总 token 不超过模型窗口上限，超长时按优先级裁剪（优先保系统提示与最新问题）。

2. 会话记忆：按会话 ID 存最近 N 轮对话（Redis 或 MySQL），拼 Prompt 时带上历史；区分「短期多轮上下文」和「长期知识库检索」。

3. 长记忆做摘要：历史轮次过长时，先用模型压缩成摘要再带入，避免撑爆窗口。

## 第 13—14 天：幻觉治理（引用溯源 \+ 限定范围 \+ 结果校验）

1. **引用溯源**：回答里标注依据来自哪些切片/文档；接口返回 answer 与 sources（文件名、章节、片段摘要），前端可展示来源。

2. **限定知识库**：系统提示强约束只能依据资料回答；检索为空或全部低于阈值时，直接返回「知识库未找到」，不调模型自由发挥。

3. **结果校验**：可选做一道自检——让模型判断回答是否能被上下文支撑，支撑不足时降级为拒答；对关键数字、规则类回答保留来源可核对。

* [ ] 回答能展示来源文档与章节，来源与回答对得上

* [ ] 知识库外的问题被明确拒答，不编造

## 第 15 天：文档增量更新与重复去重

1. 支持单篇文档更新：重新上传同名/同 ID 文档时，先删旧切片与旧向量，再写入新内容，避免新旧混杂。

2. 记录文档版本与更新时间；删除文档时级联清理其向量与切片。

3. 补一个简单的知识库管理接口：列表、上传、删除、查看切片数。

## 阶段二验收（可商用问答基线）

* [ ] 同一问题多次提问，召回切片稳定、回答一致，不随机器随机波动

* [ ] 换一批新文档，更新后旧内容不残留、新内容可检索

* [ ] 上下文超长时有裁剪/摘要策略，不报错、不超窗

* [ ] 能向别人讲清：切片、召回、重排、阈值、溯源、拒答各自解决什么问题

# 阶段三：Agent 智能体与工具编排（第 16—23 天）

问答只给信息，Agent 要能**干活**：自主判断要不要调用业务工具、调哪个、多轮取数后汇总答案。本阶段用 LangChain4j 的 AiServices \+ 工具注解落地，是 AI 应用工程师的高薪核心能力。

## 第 16—17 天：接入 LangChain4j AiServices

1. 定义一个 AiService 接口，方法接收用户消息（与可选会话 ID），返回文字回答。

2. 用 AiServices 装配：接入对话模型、注册工具 Bean、配置聊天记忆、设置系统提示。

3. 先跑通「不调工具、纯对话」的 AiService，确认框架链路通，再接工具。

```java
public interface KbAgent {
    String chat(String sessionId, String userMessage);
}
```

```java
KbAgent agent = AiServices.builder(KbAgent.class)
        .chatLanguageModel(chatModel)
        .tools(businessTools)
        .chatMemoryProvider(memoryProvider)
        .systemMessage("你是企业业务助手，必要时调用内部工具查询，回答简洁准确。")
        .build();
```

## 第 18—19 天：编写自定义业务工具

1. 把真实后端能力封装成工具类，方法上加 @Tool 注解，写清方法说明与参数说明——**工具描述写得越清楚，模型越会正确调用**。

2. 先做三个示例工具：业务数据查询（如查用户/单据状态）、规则校验（如查某项政策规则）、内部信息检索（复用阶段二的知识库检索）。

3. 工具内部调用现有 Service，返回结构化或简洁文本结果，不直接暴露数据库细节。

```java
public class OrderTools {

    @Tool("根据单据编号查询单据当前状态；参数 orderNo 为单据编号")
    public String queryOrderStatus(String orderNo) {
        // 调用订单 Service 查询，返回状态文本
        return orderService.getStatusText(orderNo);
    }
}
```

## 第 20 天：多轮工具调用与结果汇总

1. 验证场景：一个问题需要先查单据、再根据结果查规则，Agent 能连续发起多次工具调用，最后把结果汇总成自然语言回答。

2. 检查工具入参是否由模型正确抽取（编号、日期等）；抽取失败时给清晰的追问或错误提示。

3. 限制工具调用轮次上限，防止模型在工具间反复横跳；超时或超限后降级回答。

## 第 21 天：工具权限拦截与调用日志

1. 工具执行前做权限校验：当前用户是否有权查该单据/该类数据；无权则拒绝并记录，不把敏感数据返回给模型。

2. 记录每次工具调用：谁、哪个会话、调了哪个工具、入参、结果摘要、耗时、是否成功，落 MySQL 或日志表。

3. 敏感字段（手机号、证件号）在进模型前做脱敏，避免原文进入对话上下文。

## 第 22—23 天：会话隔离与多租户基础

1. 每个用户/会话独立记忆，互不串历史；切换会话时不带入他人上下文。

2. 知识库与工具按租户/部门做基础隔离：检索只召回当前用户有权访问的文档，工具查询只返回其权限范围内的数据。

3. 在实体上保留 userId / tenantId 字段，为阶段四的隔离与限额打基础。

## 阶段三验收（能干活的 Agent）

* [ ] 给出一个需要查单据的问题，Agent 自主调用工具并返回准确状态

* [ ] 复杂问题能多轮调用多个工具并汇总，不遗漏关键信息

* [ ] 无权访问的工具/数据被拦截，调用有完整日志可追溯

* [ ] 不同用户会话历史与数据互不串扰

面试话术：「我用 LangChain4j AiServices 编排工具调用，工具描述作为给模型的接口契约；执行前做权限拦截与脱敏，调用全链路落日志；并限制轮次和超时防止失控。」

# 阶段四：生产级稳定性、监控与成本管控（第 24—30 天）

这是企业最缺、多数求职者不会的部分：Demo 能跑不代表能上线。本阶段把「模型不可用怎么办、花了多少 Token、出问题怎么查、数据怎么隔离、怎么一键拉起」补齐。

## 第 24 天：超时、重试、熔断与降级

1. **超时**：对话与 Embedding 调用都设超时（读配置，默认 30 秒），避免请求挂死。

2. **重试**：对网络抖动、限流类错误做有限次重试（2 次），间隔退避；参数类、鉴权类错误不重试。

3. **熔断**：错误率或超时率达到阈值时打开熔断，一段时间内直接走降级，不再打模型，避免雪崩。

4. **降级兜底**：模型不可用时返回友好提示（「服务暂时繁忙，请稍后再试」），知识库检索仍可用；不要把堆栈或第三方报错原文抛给用户。

```text
发起调用 → 超时控制 → 失败重试(退避) → 熔断判定 → 正常返回 / 降级兜底
```

## 第 25 天：Token 用量统计、限额与成本监控

1. 每次模型调用记录：会话/用户、模型名、prompt token、completion token、总 token、时间。

2. 按用户、按天做限额（Redis 计数 \+ 配置阈值），超限拒绝并提示；便于控成本、防滥用。

3. 汇总成本指标：今日调用次数、总 Token、估算费用；提供一个简单统计接口或页面给管理员看。

4. 区分对话与 Embedding 两类消耗，便于判断成本主要来自哪里。

## 第 26 天：全链路日志与请求 ID 追踪

1. 每个请求生成唯一 requestId，贯穿接口、检索、工具调用、模型调用日志。

2. 日志记录：用户、会话、问题摘要、召回切片数、调用了哪些工具、模型耗时、Token、结果状态。

3. 出问题时凭 requestId 能还原一次问答的完整链路：检索了什么、调了什么工具、模型返回了什么。

## 第 27 天：多租户隔离与知识库权限收口

1. 检索时按 tenantId / userId 过滤向量与文档，确保只召回有权访问的内容。

2. 工具数据查询带上权限条件，越权请求在服务层拦截，而不是只靠前端隐藏入口。

3. 复查所有实体与查询都带隔离字段，避免跨租户泄露。

## 第 28 天：文档异步解析（RabbitMQ）

1. 大文档解析、切片、向量化耗时长，改成异步：上传后先落库发消息，消费者队列里逐步处理，接口立即返回「解析中」。

2. 队列记录处理状态（待处理/解析中/成功/失败），失败可重试；前端轮询或后续接消息推送。

3. 在 compose 里补 RabbitMQ 服务，消费者监听队列完成入库。

```yaml
rabbitmq:
    image: rabbitmq:3-management
    container_name: ai-kb-rabbitmq
    ports:
      - "5672:5672"
      - "15672:15672"
```

## 第 29 天：Docker Compose 一键部署

1. 把应用本身也做成镜像（Dockerfile：JDK17 基础镜像 \+ 打包 jar），compose 里编排应用与所有依赖。

2. 整理 README：环境要求、启动命令、配置项说明、默认账号、常见问题；让别人按文档能一键复现。

3. 在干净环境（或服务器）验证：clone 仓库 → 配好模型 Key → compose up \-d → 系统可访问。

```bash
mvn clean package -DskipTests
docker compose up -d --build
```

## 第 30 天：异常兜底与安全底线清单

* [ ] 模型宕机/超时/限流时有降级回答，链路不崩、不抛堆栈

* [ ] Token 统计准确，单人/单日限额生效，超限被拦截

* [ ] 凭 requestId 可还原一次问答的完整调用链路

* [ ] 跨租户、越权访问被服务层拦截，无数据泄露

* [ ] 敏感信息进模型前脱敏；模型 Key 只在配置/环境变量，不进代码仓库

* [ ] compose 在干净环境一键拉起，README 可复现

* [ ] 依赖端口不对公网暴露；管理接口加鉴权；代码提交前清理测试 Key 与本地配置

# 附录

## 30 天任务打卡表

|天数|当日任务|过关标志|
|---|---|---|
|第 1 天|装 JDK/Maven/Git/IDE/Docker，拉起 MySQL、Redis、Milvus，申请模型 Key 并自测|中间件全 running，模型返回正常回答|
|第 2 天|搭 Spring Boot 骨架、配置、统一返回与异常、健康检查|启动成功，ping 通，三库可连|
|第 3 天|文档上传接口与文本解析|上传文档得到干净纯文本|
|第 4 天|固定切片 \+ Embedding \+ 写入 Milvus|向量条数与切片一致|
|第 5 天|检索 → 拼 Prompt → 模型回答；封装调用客户端|知识内问题答对，外问题拒答|
|第 6—7 天|语义/标题层级切片，保留章节元信息|两种策略可对比召回|
|第 8 天|清洗、去重、短片段过滤、重复上传处理|无重复脏数据入库|
|第 9—10 天|粗召回 TopN \+ Rerank 重排 \+ 阈值过滤|进上下文的切片相关且不过阈值|
|第 11—12 天|上下文窗口裁剪、短期记忆、长记忆摘要|不超窗，多轮能接上下文|
|第 13—14 天|引用溯源、限定知识库、结果自检校验|回答带来源，无依据被拒答|
|第 15 天|文档增量更新、删除级联清理、知识库管理接口|更新无新旧混杂残留|
|第 16—17 天|LangChain4j AiServices 装配，纯对话跑通|AiService 可正常对话|
|第 18—19 天|封装三个业务工具（查询/规则/检索）|工具描述清晰，可被模型调用|
|第 20 天|多轮工具调用、结果汇总、调用轮次上限|复杂问题连续取数后汇总回答|
|第 21 天|工具权限拦截、调用日志、敏感字段脱敏|越权被拦，调用可追溯|
|第 22—23 天|会话隔离、按租户/部门的基础数据隔离|用户间历史与数据不串|
|第 24 天|超时、重试、熔断、降级兜底|模型异常时链路不崩、友好提示|
|第 25 天|Token 统计、限额、成本汇总|用量可查，超限被拦截|
|第 26 天|requestId 全链路日志|凭 ID 还原一次问答链路|
|第 27 天|多租户检索与服务层权限收口|无跨租户泄露|
|第 28 天|RabbitMQ 异步解析与状态管理|大文档异步入库，失败可重试|
|第 29 天|应用镜像 \+ Compose 编排 \+ README|干净环境一键拉起可访问|
|第 30 天|兜底与安全清单逐项验收、整理简历材料|清单全绿，项目可演示可讲解|

## 万能提示词库（卡住时直接用）

把下面提示词贴给 AI，括号里替换成你的实际情况；每次只解决一个具体问题。

|场景|可复制提示词|
|---|---|
|生成工程骨架|基于 Spring Boot 3\.5、JDK17、MyBatis\-Plus、MySQL、Redis、Milvus，帮我搭建一个私有知识库 RAG 项目骨架，给出包结构、pom 依赖坐标、配置文件和一个健康检查接口。|
|代码排错|这是我遇到的报错【贴完整堆栈】，相关代码【贴代码】，技术栈是【Spring AI/LangChain4j \+ Milvus】。请按「可能原因 → 定位步骤 → 修改建议」分析，先不要重写整段。|
|RAG 优化|我的 RAG 召回不准：问题是【描述现象】，切片长度【】、TopK【】、是否做了 Rerank【】。请给出切片、召回、阈值、重排序的调优建议，并说明每项解决什么问题。|
|Agent 工具|用 LangChain4j AiServices 写一个工具方法：功能是【描述业务查询】。请给出 @Tool 注解、方法说明、参数说明、返回格式，以及必要的权限校验位置。|
|稳定性改造|我的大模型调用目前没有保护。请基于现有代码补充超时、有限重试退避、熔断和降级兜底的实现思路与代码要点，说明每种策略触发条件。|
|代码审查|请按生产标准审查这段代码【贴代码】，重点看：异常处理、参数校验、SQL 注入风险、敏感信息泄露、并发与资源释放、日志是否齐全，按严重程度列问题与修改建议。|

## 新手小词典

|术语|一句话解释|
|---|---|
|RAG|检索增强生成：先从私有知识库查出相关资料，再让模型依据资料回答，减少凭空编造|
|Embedding（向量化）|把文本转成一串数字向量，语义相近的文本向量距离更近，便于检索|
|切片（Chunk）|把长文档按规则切成小块，每块单独向量化入库|
|向量库 / Milvus|专门存向量并按相似度快速检索的数据库；Milvus 是企业常用开源方案|
|Rerank 重排序|对粗召回的候选片段用更精细的模型重新打分排序，提升进上下文的精度|
|幻觉|模型一本正经地编造不存在的事实；RAG、限定范围、溯源校验都是治理手段|
|Agent / 智能体|能自主规划、调用工具完成任务的模型应用，不只是被动回答对话|
|工具（Tool）|封装给模型调用的后端能力，如查单据、查规则；模型决定何时调、传什么参|
|AiServices|LangChain4j 的声明式接口：写个接口就自动绑定模型、工具和记忆|
|熔断 / 降级|下游异常过多时切断调用走兜底，防止故障扩散；降级=用备用方案保证服务可用|
|Token|模型计费与计数的最小单位，约一个汉字对应 1—2 个 Token；用量直接影响成本|
|多租户隔离|不同单位/部门/用户的数据在存储、检索、查询上互相隔离，互不可见|
|requestId|一次请求的唯一编号，贯穿各环节日志，便于追溯排查|

## 面试亮点与项目话术

1. **一句话项目介绍**：「我做了一套企业私有知识库 RAG \+ 业务 Agent 系统，文档入库后可检索问答并溯源；Agent 能调用内部工具完成业务查询；上线侧补齐了熔断降级、Token 限额、全链路日志和多租户隔离。」

2. **能讲清的技术决策**：切片策略如何选、粗召回\+重排为什么分开做、阈值如何挡噪声、上下文超长怎么裁剪、为什么用容器名/隔离字段。

3. **能讲清的生产问题**：模型不可用怎么兜底、Token 成本怎么控、越权怎么拦、出问题怎么凭日志定位。

4. **简历写法**：按「场景 → 做法 → 结果」写，例如「设计 RAG 检索链路（切片\+召回\+Rerank\+溯源），回答可定位到来源文档；接入工具调用 Agent，支持多轮取数；实现调用熔断降级与按日限额，提升稳定性与成本可控性。」

收尾原则：每完成一个阶段，把可演示的功能、踩过的坑、对应的技术决策记进简历素材库。30 天后你得到的不只是代码，而是一套能讲清「为什么这么做、怎么保障上线」的完整项目。

> （注：部分内容由豆包工作 AI 生成）
