# CollectX 爬虫管理平台

微服务 + 爬虫任务调度平台，基于 Spring Cloud Alibaba + Vue3。

## 技术栈

| 模块 | 技术 |
|------|------|
| 网关 | Spring Cloud Gateway |
| 注册/配置中心 | Nacos |
| 后端服务 | Spring Boot 3.2 + JDK 17 |
| ORM | MyBatis-Plus |
| 消息队列 | Kafka |
| 数据库 | MySQL 8.0 |
| 搜索 | Elasticsearch 7.17 |
| 对象存储 | MinIO |
| 爬虫引擎 | WebMagic + OkHttp |
| 前端 | Vue 3 + TypeScript + Element Plus + Vite |

## 项目结构

```
collect-x/
├── crawler-common            # 公共模块
├── crawler-gateway           # API 网关 (8080)
├── crawler-user-service      # 用户/角色/权限 (8081)
├── crawler-finance-service   # 模拟投资/基金行情 (8085)
├── crawler-spider-service    # 爬虫/任务/调度 (8082)
├── crawler-ip-service       # Cloudflare IP 管理与测速 (8086)
├── crawler-search-service   # 数据搜索 (8083)
├── crawler-ai-service       # AI/RAG 服务 (8087)
├── crawler-file-service      # 文件管理 (8084)
├── crawler-worker            # 爬虫执行集群 (8090)
├── crawler-admin-web         # 前端 (5173)
├── docker/                   # 初始化脚本
└── docker-compose.yml        # 全栈部署
```

## 架构

```
Web Admin (Vue3)
      │ HTTPS
      ▼
API Gateway (8080)
      │
 ┌────┼───────────┬──────────┐
 │    │      │    │      │   │
User Finance Spider IP   Search File
 │    │      │    │          │
 └────┴──────┴────┴──────────┘
            │
    MySQL / ES / MinIO
             │
          Kafka
             │
        Worker 1..N (WebMagic 抽取)
```

## 快速开始

### 1. 启动中间件

```bash
docker-compose up -d mysql redis elasticsearch minio nacos kafka
```

等待所有容器健康后：
- MySQL: `127.0.0.1:3306` (root/root123, 库 crawler_platform 自动初始化)
- ES: `127.0.0.1:9200`
- MinIO: `127.0.0.1:9000` (控制台 9001, admin/admin123)
- Nacos: `127.0.0.1:8848`
- Kafka: `127.0.0.1:9092`

Kafka 任务 topic 按环境隔离：默认环境使用 `spider_task_topic-default`，本地环境使用
`spider_task_topic-local`，避免本地和 Docker 环境互相消费爬虫任务。

程序日志会携带 `environment` 字段：本地 Profile 为 `local`，未激活 Profile 的 Docker/默认环境为
`default`。Logstash 查询时请按该字段过滤，避免混看不同环境日志。

> IK 分词器：需手动将 IK 插件放入 ES 的 plugins 目录后重启，否则搜索退回标准分词。

### 2. 启动后端服务

本地构建后端（需 JDK 21 和本地 Maven；只生成各模块的 JAR，不构建 Docker 镜像）：

```bash
./scripts/build-local.sh
```

构建脚本会检查 Maven 实际使用的 Java 版本。若提示低于 21，请将 `JAVA_HOME` 指向 JDK 21 或更高版本，并将其 `bin` 目录加入 `PATH`；可用 `mvn -version` 确认 Maven 使用的 JDK。

构建产物位于各模块的 `target/` 目录。只构建某个服务及其 Maven 依赖时，例如：

```bash
./scripts/build-local.sh -pl crawler-gateway -am
```

本地运行后端（需 JDK 21）。每个服务配有独立的 Maven 启动脚本：脚本自动检查 Maven 使用的
JDK 版本（需 21+）、构建该模块及其依赖（crawler-common）到本地仓库，再以 `spring-boot:run`
启动，默认激活 `local` profile，并带上与 Docker 入口一致的
`-Dnacos.logging.default.config.enabled=false`：

```bash
./scripts/run-gateway.sh    # API 网关 (8080)
./scripts/run-user.sh       # 用户/角色/权限 (8081)
./scripts/run-spider.sh     # 爬虫/任务/调度 (8082)
./scripts/run-search.sh     # 数据搜索 (8083)
./scripts/run-file.sh       # 文件管理 (8084)
./scripts/run-finance.sh    # 模拟投资/基金行情 (8085)
./scripts/run-ip.sh         # Cloudflare IP 管理 (8086)
./scripts/run-ai.sh         # AI/RAG (8087)
./scripts/run-worker.sh     # 爬虫执行集群 (8090)
```

脚本支持的环境变量与参数：`SPRING_PROFILES=default` 切换 profile、`SKIP_BUILD=1` 跳过构建
步骤、`-h` 查看帮助；其余参数（如 `-Dserver.port=9080`）原样透传给 Maven。worker 首次运行前
需安装 Playwright 浏览器内核：`mvn com.microsoft.playwright:playwright:1.51.0:install`。

也可以直接用 Maven 启动（需先确保依赖已构建安装）：

```bash
# 依次启动（每个模块独立端口）
mvn -pl crawler-gateway spring-boot:run
mvn -pl crawler-user-service spring-boot:run
mvn -pl crawler-finance-service spring-boot:run
mvn -pl crawler-spider-service spring-boot:run
mvn -pl crawler-ip-service spring-boot:run
mvn -pl crawler-search-service spring-boot:run
mvn -pl crawler-file-service spring-boot:run
mvn -pl crawler-worker spring-boot:run
```

或通过本地预编译 JAR 构建轻量运行镜像并启动全部应用：

```bash
./scripts/build-docker-images/build-all.sh
docker-compose up -d crawler-gateway crawler-user-service crawler-finance-service crawler-spider-service \
  crawler-ip-service crawler-search-service crawler-file-service crawler-worker crawler-admin-web
```

Compose 默认使用本地 `latest` 镜像，不在 `docker compose up` 时编译源码。`build-all.sh` 会先用本机 Maven 构建全部后端模块，再为每个镜像只发送对应 JAR 和运行 Dockerfile；前端镜像仍在 Node 构建阶段运行 `npm ci` 和生产构建。修改源码后请先重新构建镜像，再启动或重建对应容器。使用自定义 `IMAGE_TAG` 时，构建与 Compose 启动都需设置相同标签。

### 本地 Docker 镜像构建（可选）

以下命令用于本地构建应用镜像。脚本先调用本机 Maven 构建后端，再构建仅包含运行时 JRE 和对应 JAR 的镜像。

```bash
./scripts/build-docker-images/build-all.sh
```

脚本默认最多并行构建 2 个镜像；可通过 `-j` / `--jobs` 或 `BUILD_JOBS` 调整并行数，例如：

```bash
./scripts/build-docker-images/build-all.sh --jobs 4
BUILD_JOBS=3 ./scripts/build-docker-images/build-all.sh
```

也可以继续通过对应的 `crawler-*.sh` 脚本单独构建镜像。默认镜像标签为 `latest`，可通过 `IMAGE_TAG` 指定其他标签。

GitHub Actions 会在 Java 21 环境中编译各服务 JAR，再用小型临时构建上下文制作运行镜像；不会在 Docker 构建阶段重复运行 Maven。前端镜像继续由其多阶段 Dockerfile 构建。

推送格式为 `vX.Y.Z` 的 Git 标签即可发布新版本：Actions 会构建并推送全部服务镜像到 GitHub Container Registry，全部成功后自动创建 GitHub Release 并生成变更说明。例如：

```bash
git tag v1.0.0
git push origin v1.0.0
```

发布镜像使用 `ghcr.io/<仓库所有者>/<服务名>:<版本号>` 标签；版本镜像会保留，不受未标记镜像清理影响。

前端容器使用 Nginx 提供生产构建文件，并将 `/api` 请求转发到网关：

```bash
docker-compose up -d crawler-admin-web
# http://127.0.0.1:5173
```

本机可在被 Git 忽略的 `docker-compose.override.yml` 中覆盖 MySQL root 和各服务的 `MYSQL_PASSWORD`；Compose 会自动合并该文件。不要将包含真实口令的覆盖文件提交到仓库。已有 MySQL 数据卷不会因修改环境变量而自动更改数据库用户密码；必须确保覆盖配置与数据库当前密码一致。

Compose 内默认使用 `http://crawler-gateway:8080`，适用于前端与网关位于同一 Docker 网络的场景。若在 1Panel 中单独部署前端容器，请为其设置 `API_UPSTREAM` 环境变量，值为**从前端容器内部可访问**的网关地址，例如 `http://<网关容器IP或网络别名>:8080`。配置后重建并重新部署前端镜像；浏览器仍通过同域 `/api` 请求，不需要在前端源码中配置 API 地址。

已有数据库升级时，需执行 `docker/mysql/migration/008_spider_skip_tls_verify.sql` 和 `docker/mysql/migration/052_task_log_cleanup_time.sql`，再部署更新后的服务。爬虫配置中的“跳过 TLS 校验”默认为关闭；仅当目标站点证书异常且确认站点可信时才应开启，启用后会跳过 HTTPS 证书链及主机名校验。任务页“并发策略”可配置已完成任务及日志的每日清理时间（上海时区，默认凌晨 3:00），也可立即清理超过已保存保留期限的终态任务；新建数据库已包含所需配置。

权限管理支持单独控制目录或菜单是否显示在侧边栏；隐藏节点及其子菜单不会出现在侧边栏，但权限分配和路由访问不受影响。已有数据库升级时执行 `docker/mysql/migration/075_permission_menu_visibility.sql`；新建数据库已包含该字段。

AI/RAG 配置保存在 `ai_rag_config` 表中，向量模型及 Top K 保存在 `ai_rag_vector_model` 表中，独立的文档分块策略保存在 `ai_rag_chunk_strategy` 表中，聊天模型与各自的 API Key 保存在 `ai_rag_chat_model` 表中，TTS 模型与各自的 API Key 保存在 `ai_tts_model` 表中，ASR 模型保存在 `ai_asr_model` 表中。供应商（提供方类型、服务地址和 API Key）保存在 `ai_model_provider` 表中，聊天、向量、重排、TTS、ASR 和音乐生成模型通过 `provider_id` 关联供应商（TTS/ASR 模型可选的供应商类型为 openai、dashscope、siliconflow、audio.cpp；音乐生成模型不限供应商类型，其调用协议由接口风格决定）：保存模型时自动写入所选供应商的提供方类型与服务地址，未单独配置密钥的模型沿用供应商密钥，修改供应商地址或密钥会同步到已绑定的模型并刷新运行时配置，被模型引用的供应商不能删除。audio.cpp（提供方类型 audiocpp）对应本地音频推理服务 audiocpp_server（https://github.com/0xShug0/audio.cpp），提供 OpenAI 兼容的 /v1/audio/speech、/v1/audio/transcriptions 与 /v1/models 接口，默认无鉴权：该类型 TTS/ASR 模型无需配置 API Key 即可保存并参与语音合成，服务地址未带 /vN 版本前缀时自动补全 /v1，拉取模型列表按模型条目的 task 字段过滤（TTS 取 tts/clon、ASR 取 asr），语音合成未启用 audio.cpp 可选 MP3 编码前端时按 WAV 返回并以 .wav 保存。分块流程按文档字符数范围和文档类型自动选择策略；多条策略命中时按优先级从高到低选择，未命中时使用默认策略。分块策略类型为固定字符、按段落、递归分隔符、语义分块（embedding 相似度边界）、代码结构（AST）与智能分块（INTELLIGENT）：智能分块把文档按空行切成编号段落、按 6000 字符窗口分批送 RAG 聊天模型通读（上一批末尾段落作为“上文回顾”保持跨批上下文），由模型理解内容结构后返回“应开始新分块”的段落编号，代码按边界组装并对边界之间超限的组贪心拆分兜底、过小合并兜底；聊天模型未配置或调用失败时该篇自动退化为递归分隔符分块，不中断向量化任务；该类型每次分块都会调用模型，时延与成本更高，默认不预置，可在分块策略管理中按需创建并用长度/类型条件限定适用范围。每个向量分块都会记录命中的策略 ID 和名称，并在知识库文档分块详情中展示。管理员可在文档管理页维护分块策略、触发条件和策略优先级。知识库排除状态保存在 `ai_rag_excluded_document` 表中。已有数据库部署 AI 服务前执行 `docker/mysql/migration/053_ai_rag_config.sql` 至 `docker/mysql/migration/096_ai_tts_generation.sql`（093、094 为 Finance 服务迁移）；新建数据库会自动创建默认和 local 环境配置、聊天记录表及默认向量和聊天模型。AI 服务根据 Spring profile 选择对应配置行（`local` 或 `default`）。聊天模型可指定唯一默认模型，新对话默认使用该模型。管理员在知识库管理页维护 RAG 配置，查看文档和索引状态、按关键词搜索、查看详情、单篇重新向量化、排除文档以及批量重建向量索引；向量、聊天、重排、TTS 和 ASR 模型、音乐生成模型以及模型供应商在模型管理页的各自标签页维护（「音乐生成」标签以列表管理音乐生成模型：服务地址与 API Key 关联供应商、未单独配置密钥时沿用供应商密钥，另存档案名称、接口风格与启用状态，供应商变更自动同步；可设默认模型（全局唯一，音乐生成表单默认选中并带「默认」标识，创建首个模型时自动成为默认，删除默认模型按排序自动顺延，未指定 protocolId 生成时也优先默认模型）；启动种子档案不关联供应商、使用自身配置，编辑时需选择供应商；AI 辅助 Token 预算在音乐生成页的「接口配置」中维护（仅管理员）；生成参数默认值（时长下限、时长默认、时长上限、推理步数、采样器模式、循环深度、语言）与音频格式（mp3/wav，仅 ACE-Step 1.5）按模型维护在「音乐生成」标签的模型配置中，生成表单切换模型时按所选模型的参数初始化；生成请求未指定的参数按所选模型的配置生效（模型未配置时按全局默认 1/200/600/15/ab3/2/auto），时长在提交阶段按所选模型的下限/上限校验——上限默认 600 秒与音乐模型单次生成能力一致（ACE Music 模型 0.08–600 秒，下限默认 1 秒），超出区间时给出明确提示而非服务原始 400）。语音合成功能在「语音合成」页（菜单权限 `ai:tts`，路由 `/ai-tts`）使用：选择 TTS 模型（audio.cpp 供应商的模型无需配置 API Key）、可选音色（留空使用服务默认音色）与不超过 4096 字的文本，调用模型服务地址下的 OpenAI 兼容 `/audio/speech` 接口合成音频（请求超时约 180 秒，音频上限 64MB），音频写入 MinIO 桶 `crawler-tts`（`MINIO_TTS_BUCKET` 可覆盖，桶不存在时自动创建）并保存生成历史（`ai_tts_generation` 表，仅记录所有者可见）；接口为 `POST /api/ai/tts/generate`、`GET /api/ai/tts/history`（分页并按合成文本关键词搜索）、`GET /api/ai/tts/history/{id}/audio`（内联播放）与 `DELETE /api/ai/tts/history/{id}`，播放、下载与删除仅限记录所有者或管理员。各标签页行操作提供「复制」：以该行供应商/模型/参数预填新增弹窗，名称自动取「X 副本」（与已有名称冲突时追加序号），不复制 API Key（留空时模型沿用供应商密钥）、聊天模型不设为默认，保存即创建一条同配置的新记录。升级迁移会把现有聊天配置和 API Key 转为默认聊天模型。RAG 配置也可通过 `GET /api/ai/rag/config`、`PUT /api/ai/rag/config` 管理并即时生效。排除文档仅从 RAG 知识库移除，保留在爬虫源索引和普通搜索中；批量重建会跳过已排除文档，且只操作当前知识库的文档：UPLOAD 类型知识库只重建本知识库上传的文档，ES_INDEX 类型知识库不会重新向量化其他知识库上传的文档。向量索引名称变更后，配置事务提交时会删除不再使用的旧索引；仍被其他环境引用的索引不会删除。API Key 不会在读取接口中返回。登录用户的智能体会话、问答、首响应等待时间、思考及回答生成耗时和引用来源保存在数据库中，用户只能读取和删除自己的会话。RAG 参数不再从环境变量读取。

知识问答检索按“决策层 → 多路召回 → 融合与重排 → 相关性门控 → 最终上下文”执行，全部参数在 `application.yml` 的 `app.ai.retrieval.*` 中配置，不涉及数据库变更。向量召回默认使用 ES 原生 knn（HNSW 近似最近邻 + 前置过滤 + int8 量化重打分）替代 script_score 全量暴力扫描，大索引下延迟显著下降；索引向量字段未启用 knn 索引（ES 9 的 dense_vector 默认启用，早期版本创建的索引可能未启用）时自动回退 script_score 暴力检索本次查询，并缓存该索引的结论 5 分钟避免每次查询重试，`app.ai.retrieval.vector-search-mode` 可固定为 `knn`（错误直接上抛）或 `script`（始终暴力扫描）；knn 分数为 `(1+cosine)/2`，进入融合与门控前换算回与 script_score（`cosine+1`）相同的口径，相关性阈值语义不变；新建全局向量索引时显式声明 `index:true` 与 `similarity:cosine`。决策层用词面规则（中文线索词表与英文词边界正则，不调用大模型，零额外时延）识别问题意图：寒暄/元问题、精确实体查找、列举/汇总、释义/原理、通用问答，据此决定召回通道与各通道在加权 RRF 中的权重、是否启用语义改写、是否跳过检索（寒暄类短问题直接结合对话历史作答）、召回池放大比例（动态 TopK，受 `recall-pool-min`/`recall-pool-max` 夹逼）以及列举/汇总类问题的单文档 chunk 下限。召回通道为：向量召回（原问题 + 聊天模型改写的语义变体）、IK 关键词召回（BM25，heading/title/content 加权）、结构化精确召回（引号短语、编号、版本号、URL、文件名走短语匹配并叠加知识库与爬虫范围过滤，即 SQL/Filter 分支）；多路结果按加权 RRF（k=60）按文档聚合融合，同一分块跨路命中时合并召回通道与向量相似度。知识库配置了重排模型时按 cross-encoder 相关性分排序取前 topK，未配置或重排失败时退化为 RRF 顺序。相关性门控在低于 `rerank-min-score`（已重排）或 `dense-min-score`（未重排，按向量 cosine，同文档最佳 cosine 兜底）时丢弃候选，全部被丢弃时直接回复“未检索到相关记录”而不再让模型勉强作答；结构化精确命中与向量路从未召回的关键词命中不受 cosine 阈值约束。最终上下文按聊天模型上下文窗口扣除对话历史与提示词后的字符预算裁剪（`max-context-chars` 可直接指定），被裁剪的分块不再出现在返回来源中，保证答案里的 [n] 引用编号与实际注入模型的资料一致；最相关的一条必须保留，单独超预算时截断其正文压进预算（来源摘要以省略号提示内容缺失），避免上下文超出预算导致模型侧报错。聊天窗齿轮（设置弹层）可按会话覆盖四项策略：「检索决策」= 跟随服务端 / 按意图决策 / 固定混合，对应请求字段 `strategyAuto`（固定混合时不做意图判定、召回池不放大、不跳过寒暄检索）；「召回意图」= 自动识别 / 寒暄（跳过检索）/ 精确编号查找 / 列举汇总 / 释义原理 / 通用问答，对应请求字段 `retrievalIntent`（取值 `chitchat`/`exact_lookup`/`aggregate`/`concept`/`general`，指定后本次跳过词面意图判定、直接按该意图选通道与权重与召回池，并视为启用决策层；选“寒暄”时即使服务端未开启寒暄跳过也会跳过检索），齿轮的“自动识别”项会提示上一次回答实际识别到的意图；「召回通道」= 按意图 / 向量+改写+关键词+精确 / 向量+改写 / 向量+关键词 / 仅向量，对应请求字段 `recallRoutes`（取值 `vector`/`semantic`/`keyword`/`structured`，向量路始终启用作为兜底）；「相关性阈值」= 自动 / 不过滤 / 0.05~0.30，对应请求字段 `relevanceThreshold`。请求显式给值时优先于服务端 `app.ai.retrieval.*` 的对应开关与阈值（服务端关闭决策层或门控时，请求也可以临时启用）；齿轮按钮的悬停提示会按同一顺序汇总当前生效的七项设置；弹层内也按检索流程分组显示（决策 / 召回 / 融合与过滤 / 输出），意图选项按检索强度递减排列、「寒暄（跳过检索）」放最后，数值选项一律升序。每次问答响应新增 `retrieval` 检索轨迹（意图、召回通道与权重、语义改写变体、实际召回池、被门控丢弃条数、生效阈值、上下文分块数与字符预算），并随回答存档在 `ai_chat_message.retrieval_json`（迁移 `092_ai_chat_message_retrieval.sql`），检索轨迹仅随消息存档、接口仍返回 `retrieval` 字段，聊天页不在每条回答下方展示该行；来源列表新增 `denseScore`、`rerankScore`、`recallRoutes` 便于定位召回问题；检索决策（意图与生效策略）、各召回路的命中条数与召回到的具体分块（分块 ID、标题、分数）、加权 RRF 融合后的候选、分数与命中路，以及重排后的候选与重排分均写入日志，便于排查召回质量与排序效果。

文件管理在大数据量下的列表查询优化，已有数据库需依次执行 `docker/mysql/migration/043_file_metadata_page_indexes.sql`、`docker/mysql/migration/044_file_metadata_title_ngram.sql`、`docker/mysql/migration/045_file_metadata_referrer.sql` 和 `docker/mysql/migration/046_file_metadata_source_unique.sql`；新建数据库会自动创建所需索引和来源地址字段。若 `046` 因重复源地址而执行失败，请先处理重复记录后重试。

文件管理页支持手动上传 PDF、Markdown 文档并在线预览：工具栏“上传文件”弹窗可多选上传（仅 `.pdf`、`.md`、`.markdown`，单个不超过 100MB、一次最多 20 个），文件归类为新增的 `document` 分类，标题自动取文件名，可选关联到指定爬虫；无数据库变更（分类为自由文本字段）。上传后的文档行操作提供“预览”：PDF 通过新增的内联预览端点 `GET /api/file/preview?bucket=&objectName=` 在浏览器内置阅读器中直接打开（该端点仅放行 pdf/md/markdown/txt 扩展名白名单，避免内联 HTML/SVG 带来的 XSS 风险，并支持“新窗口打开”和下载）；Markdown 由前端拉取原文后用 markdown-it 渲染并经 DOMPurify 消毒，弹窗内可在“预览/源码”两种视图间切换。分类筛选下拉新增“文档”选项。

启用模拟投资功能时，已有数据库需依次执行 `docker/mysql/migration/017_paper_investment.sql`、`docker/mysql/migration/018_investment_type_menus.sql`、`docker/mysql/migration/019_merge_stock_trading_into_investment_overview.sql`、`docker/mysql/migration/020_fund_history_cache.sql`、`docker/mysql/migration/021_fund_watchlist.sql`、`docker/mysql/migration/022_fund_catalog.sql`、`docker/mysql/migration/023_move_fund_pages_to_catalog.sql`、`docker/mysql/migration/024_fund_profile.sql` 和 `docker/mysql/migration/027_fund_refresh_schedule.sql`。模拟投资和基金行情由独立的 `crawler-finance-service` 提供；模拟账户在用户首次打开功能时创建，每个账户默认有 ¥100,000 虚拟资金。投资页面包含投资总览、基金管理和股票管理；从基金或股票管理页的“管理操作”下拉框进入同步管理。基金管理按代码、名称或拼音筛选基金；基金目录可在同步管理页面更新。基金详情首次请求时若数据库没有档案，会自动从东方财富获取并保存；之后展示已保存的档案与缓存行情，可点击“更新基金档案”主动刷新基金规模、管理团队、费率及投资背景等信息。场内基金和场外基金行情/定投页面通过基金管理目录页上的按钮弹窗打开。关注清单在弹窗中维护，已有缓存可手动更新或清除；取消关注不会删除已有缓存。可在关注清单中设置全局自动同步频率：每小时整点、每个工作日 18:30 或每周一 18:30（上海时区，默认为每个工作日 18:30）。实时行情来自腾讯财经公开报价接口；场内基金历史行情和周定投回测使用腾讯历史行情接口，场外基金历史净值和周定投回测使用东方财富接口。场内和场外历史行情均会缓存到数据库，查询时可选择 API（查询后缓存）或数据库；选择数据库时需要先通过 API 查询缓存对应代码、周期和日期范围的数据。finance-service 自动刷新数据库中已有缓存或关注清单中的基金历史行情（场内日/周/月线和场外净值）；刷新只重查最近数据窗口，以更新近期及最近公布的行情。历史行情分析包含区间/年化收益、最大回撤、年化波动率、夏普/索提诺比率、月度收益和滚动一年收益；风险调整比率假设无风险利率为 0%，场内使用复权收盘价，场外优先使用累计净值，缺失累计净值时使用单位净值。定投回测同时按相同累计投入对比区间首日一次性买入，费用和整手规则依基金类型估算。所有指标基于所选历史区间，不代表未来收益。场外基金定投回测中，申购费率从每期投入中扣除，期末赎回费按用户输入的比例估算；实际净值公布、申购确认和持有期赎回费可能与模拟假设不同。

股票管理需在已有数据库执行 `docker/mysql/migration/025_stock_management.sql`。股票目录默认从新浪财经公开接口同步 A 股代码和名称（不需要 API Key；该接口不提供行业字段），并按代码识别市场；可通过 Finance 服务配置项 `investment.stock-list-url` 覆盖目录接口地址。股票详情通过东方财富补充并保存上市公司档案，另提供腾讯财经日线历史行情查询与缓存、每周定投回测（并与相同投入的一次性买入对比）；使用已有数据库时还需执行 `docker/mysql/migration/026_stock_history_cache.sql`。历史行情可选 API 查询并缓存或读取数据库已有缓存；回测按前复权收盘价、100 股整手和佣金 0.03%（最低 ¥5）估算，不含卖出及印花税。目录中的“模拟投资”操作会打开预填股票代码的模拟交易窗口。请确认部署 Finance 服务的主机能够通过 HTTPS 访问所配置的数据源。

股票关注清单需在已有数据库执行 `docker/mysql/migration/028_stock_watchlist.sql`、`docker/mysql/migration/030_stock_refresh_schedule.sql` 和 `docker/mysql/migration/051_stock_refresh_trigger_time.sql`。股票管理页面可从目录关注/取消股票，在首页和关注清单中查看最新缓存收盘价及数据库历史走势，并可手动更新行情；自动同步支持每小时整点、每个工作日或每周一运行，后两种可自定义执行时间（上海时区，默认为每个工作日 18:35）。Finance 服务会自动刷新关注股票最近 30 天的日线行情。

Cloudflare IP 优选由独立的 `crawler-ip-service`（8086）提供，已有数据库需依次执行 `docker/mysql/migration/036_cf_ip_management.sql`、`docker/mysql/migration/037_remove_vless_fields.sql`、`docker/mysql/migration/038_cf_ip_candidate_colo.sql`、`docker/mysql/migration/039_cf_ip_range_colo.sql`、`docker/mysql/migration/041_cf_ip_range_enabled.sql` 和 `docker/mysql/migration/042_cf_ip_management_incremental.sql`。管理员可从 Cloudflare 官方接口初始化 IPv4/IPv6 CIDR 清单，并为全球任播网段维护自定义地区标签；每个网段可单独启用或停用，优选抽样仅使用已启用网段；每个网段默认抽测一个地址，最多每段 5 个且单次总量限制为 200 个，IPv6 网段不会展开；抽样会跳过候选列表中已有的 IP，重复执行时继续抽取尚未添加的地址。常规探测记录从 IP 服务主机 TCP 连接候选 IP:443 的耗时、针对指定 SNI 且校验证书的 TLS 握手耗时，以及经 `speed.cloudflare.com` 获取约 30 MB 的 HTTPS 下载速度（Mbps），每次仅并发测试一个 IP；若测速响应包含 `CF-Ray`，会提取其 PoP 代码并作为该次探测到达的数据中心保存，代表 IP 服务主机当时的网络路由结果，不是该 IP 的固定地理位置。CIDR 的机房代码按其关联候选 IP 当前观测到的 colo 多数票自动归类，票数相同时以最近一次有效观测为准；未能取得新的 `CF-Ray` 时保留先前观测。SNI 仅随常规 TLS 本次测试结果返回，不存入数据库，前端刷新后不会保留。也可手工添加公网 IP，批量常规测试最多 100 个样本；可导出当前页面会话内使用当前 SNI 测试通过的 IP、端口、SNI 和测试指标 CSV，供配置 v2rayN 节点时使用（该 CSV 不是可直接导入的完整节点配置）。公开接口 `GET /api/cf-ip/available?count=10` 无需鉴权，从已测试、测速值有效、状态为“可连接”且速度严格大于 10 MB/s（80 Mbps）的候选 IP 中随机返回 `text/plain` 文本，每个 IP 一行，格式为 `IP#地区 自选官方优选 速度MB/s`；速度由 Mbps 除以 8 换算并保留两位小数，单次数量范围为 1–100。管理用的可用 IP 接口 `GET /api/cf-ip/available/ips` 同样只返回速度严格大于 10 MB/s（80 Mbps）的 IP。相关接口仅读取测试结果，不执行网络探测。

IP 管理页支持分别对当前全部“可连接” IP 和全部“连接失败” IP 重新进行 TCP、TLS 和测速测试；重试按每批最多 100 个分批执行，未测试的候选仍可通过“测试全部”处理。

投资总览与股票模拟交易已移至股票管理页面的按钮弹窗中；已有数据库需执行 `docker/mysql/migration/029_move_investment_overview_to_stock_management.sql` 移除旧的独立菜单权限，原 `/investment/overview` 地址会兼容跳转至股票管理页面。

基金和股票管理页的“管理操作”下拉框提供“同步管理”弹窗，分别管理对应目录同步和历史行情同步，可查看任务记录并配置历史行情 API 与并发。历史行情任务可同步目录中全部基金（场内日/周/月线、场外净值）或股票（日线）。手动查询股票或场内基金历史行情时，可按次选择 API：Tencent 或 Eastmoney；设置中可多选启用可供手动查询选择的 API。两种数据源均由 Finance 服务中的 Java HTTP 客户端调用。后台“同步全部历史行情”仍使用现有 Tencent 数据源路径，不受手动查询 API 选择或启用列表影响。任务按标的记录状态、同步数据点数与错误详情；执行中的任务可取消，当前标的完成后停止，尚未开始的标的会标记为已取消，已写入的数据不会回滚。已结束的任务（已取消、失败，或已完成但仍有未成功标的）可在“同步记录”弹窗用两个动作恢复：“继续同步”（`PUT /api/investment/history-sync/{id}/resume`）只把尚未同步过的标的重新排队（等待中、已取消，以及中断残留的同步中标的），已失败的标的保持失败不重跑，任务的失败计数因此保留；“重试”（`PUT /api/investment/history-sync/{id}/retry`）把除已成功外的标的全部重新开始（含已失败的），失败计数清零。两者都不重复请求已成功的标的，配合每个标的的覆盖判定也只补真正缺失的数据；同一类型仍有正在执行的任务时不会启动。若任务状态仍是等待中/同步中/正在取消但工作线程已消失（线程异常退出、提交后从未执行），可在同步记录里点“强制继续”（`PUT /api/investment/history-sync/{id}/force-resume`）接管：后端按工作线程是否存活判定，仍在正常执行时直接拒绝；接管时先把任务落为失败再按“继续同步”的范围重新排队（已失败的标的需要再用“重试”），因此中途再失败也能继续恢复。同步记录里的标的列表可按同步状态（等待中/同步中/成功/失败/已取消）和代码或名称关键词筛选，条件在翻页与 3 秒轮询中保持，分页总数按筛选后的结果统计（相关接口的可选参数为 `status`、`keyword`）。基金管理目录每行的操作里也可为单只基金发起“同步全部历史行情”（`POST /api/investment/fund-management/history-sync?fundType=&code=`）：与全量同步走完全相同的任务与执行逻辑（先补齐基金档案、按配置的单次拉取跨度分段、已覆盖则直接跳过、同样可取消/继续/重试/强制继续），只是任务只包含这一只基金，创建后弹窗直接打开同步记录显示进度；同一时间仍只允许一个基金历史行情任务（与全量任务互斥），基金不在目录中会提示先同步目录。基金与股票目录的查询结果可勾选后批量发起“批量同步全部历史行情”（`POST /api/investment/history-sync/batch`，请求体为 `instrumentType` 与 `items`：基金项含 `fundType` 和 `code`，股票项只需 `code`）：勾选跨页保留、换查询条件时清空，单次最多 1000 个标的；写入任务的标的只取目录中真实存在的行，请求里不在目录中的会被跳过（任务说明里记入匹配与跳过数量，全部都不在时直接报错、不落空任务），同样共用同一套执行逻辑（先补档案、按配置跨度分段、已覆盖则直接跳过、可取消/继续/重试/强制继续），并按同一类型与全量任务互斥。弹窗内可配置历史行情任务并发数（1-20）和请求间隔（默认 1000 毫秒，0 表示不限制）；间隔限制 Finance 服务所有历史行情 API 请求的开始频率，两个请求开始之间至少经过配置时长。弹窗内还可配置单次拉取跨度（30-366 天，默认 365）：历史区间按该跨度切成若干段逐段请求，场内日/周/月线和股票日线在腾讯行情客户端内切分，场外净值在同步任务中切分，手动查询的 Tencent 历史行情同样按该跨度分段；跨度越小，被限流或出错时需要重做的数据越少但请求总数更多，跨度越大请求更少但受接口单次返回条数上限约束（腾讯接口单次最多返回约 320 条，因此上限取 366 天）；区间很长而跨度很小时（如成立日期无法确定、起点回退到 1900 哨兵）会按“单个标的单次查询最多 250 段”自动放大实际跨度，避免请求数量失控。并发数、间隔及单次拉取跨度保存后立即生效且在服务重启后保留；已在途的单次查询保持开始时长到的跨度，之后的请求与标的使用新值。已有数据库升级时需依次执行 `docker/mysql/migration/031_history_sync_tasks.sql`、`docker/mysql/migration/032_history_sync_concurrency.sql`、`docker/mysql/migration/033_history_sync_apis.sql` 和 `docker/mysql/migration/035_history_request_interval.sql`；若曾保存过 BaoStock/AKShare 配置，再执行 `docker/mysql/migration/034_history_sync_java_providers.sql`；启用单次拉取跨度配置再执行 `docker/mysql/migration/094_history_sync_chunk_days.sql`。

### 3. 启动前端

```bash
cd crawler-admin-web
npm install
npm run dev        # 开发模式 http://127.0.0.1:5173
npm run build      # 生产构建到 dist/
```

生产构建会按路由延迟加载页面，单独缓存 Vue 运行时，并仅打包页面实际引用的 Element Plus 组件和图标。

### 4. 登录

默认账号（密码均为 `admin123`）：
- 管理员: `admin`
- 普通用户: `user`

## 基金关注清单自动同步

关注清单支持每小时整点、每个工作日或每周一自动同步；工作日和每周同步时间可在关注清单中自定义（上海时区，默认工作日 18:30）。已有数据库需执行 `docker/mysql/migration/050_fund_refresh_trigger_time.sql`；新建数据库已包含该配置。

## 核心流程

1. 前端创建爬虫（配置起始URL、类型、深度、调度）
2. spider-service 生成任务记录，投递 Kafka
3. worker 消费消息，WebMagic 解析页面
4. 抓取内容写入 ES（全文检索）+ 原始 HTML 存入 MinIO
5. 任务状态/日志回写 MySQL
6. 前端 Dashboard 展示统计，搜索页查询 ES 数据

## 端口清单

| 服务 | 端口 |
|------|------|
| Gateway | 8080 |
| User Service | 8081 |
| Finance Service | 8085 |
| Spider Service | 8082 |
| Search Service | 8083 |
| AI Service | 8087 |
| File Service | 8084 |
| Worker | 8090 |
| 前端 Dev | 5173 |
| Nacos | 8848 |
| MySQL | 3306 |
| ES | 9200 |
| Kibana | 5601 |
| MinIO | 9000 / 9001 |
| Kafka | 9092 |
| Redis | 6379 |

## Swagger 文档

各服务启动后访问 `http://127.0.0.1:端口/swagger-ui.html`。

杀掉全部服务进程

pkill -9 -f 'Application'


freedom.domain.email@gmail.com


sk-3N_e2cnzIc0cjlxUJ5u2sRCQLvLBUHKJKEOCirVPkDo