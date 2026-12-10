# AI 模型接入点重构：kind 分型 + 页面配置启动

- 日期：2026-12-09
- 状态：设计已确认，待写实施计划
- 影响范围：`llm_provider_config` 表重建、启动播种链路删除、语音 ASR/TTS 配置迁库、对外 API 形状变化、前端设置页与错误提示

## 0. 目标与非目标

**目标**

1. `llm_provider_config` 增加模型类型维度（chat / embedding / asr / tts），四种类型共用一张表，类型专属参数存 JSON。
2. 服务启动不再要求任何 AI api key。启动后通过设置页配置；某类 AI 服务未配置时，调用它的业务入口直接返回明确错误，前端 toast 提示并引导去设置页。
3. 顺带消除现有的两处割裂：语音 ASR/TTS 走 yaml、其余走数据库；embedding 与 chat 被迫共用同一个 key。

**非目标**

- 不做多用户/权限（项目当前无任何认证层，未配置 `SecurityFilterChain`）。
- 不做配置变更历史、审批流、灰度切换。
- 不引入前端 UI 框架、i18n、React 测试框架。
- 不迁移会话表的 `llm_provider` 标签列（见 §8）。

**当前用户环境无历史数据**，因此本次迁移是纯 DDL，不需要数据搬迁脚本。

## 1. 数据模型

### 1.1 目标表结构

```sql
-- V20261209__rebuild_llm_provider_config.sql
DROP TABLE IF EXISTS llm_provider_config;
CREATE TABLE llm_provider_config (
  id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  kind               SMALLINT     NOT NULL,   -- 1 CHAT 2 EMBEDDING 3 ASR 4 TTS
  provider           SMALLINT     NOT NULL,   -- 厂商枚举，见 §3.1
  name               VARCHAR(128) NOT NULL,
  base_url           VARCHAR(512) NOT NULL,
  api_key_ciphertext VARCHAR(4096),
  api_key_nonce      VARCHAR(64),
  config             TEXT         NOT NULL DEFAULT '{}',
  created_at         TIMESTAMP(6) NOT NULL,
  updated_at         TIMESTAMP(6) NOT NULL,
  CONSTRAINT uk_llm_provider_kind_name UNIQUE (kind, name),
  CONSTRAINT ck_llm_key_pair CHECK ((api_key_ciphertext IS NULL) = (api_key_nonce IS NULL))
);
CREATE INDEX idx_llm_provider_kind ON llm_provider_config (kind);

DROP TABLE IF EXISTS llm_global_setting;
CREATE TABLE llm_active_binding (
  kind       SMALLINT PRIMARY KEY,
  binding_id BIGINT,                          -- NULL = 该类型未启用；无外键
  updated_at TIMESTAMP(6) NOT NULL
);
INSERT INTO llm_active_binding (kind, binding_id, updated_at)
VALUES (1, NULL, now()), (2, NULL, now()), (3, NULL, now()), (4, NULL, now());
```

### 1.2 字段决策依据

- **`id BIGINT` 代理主键**：业务语义全在 `(kind, name)` 上，主键只承担引用职责，避免把可变字符串当外键目标。
- **`kind` + `provider` 都用 SMALLINT**：`kind` 是封闭的 4 值集合，`provider` 是受控厂商枚举，两者都要在索引与约束里参与比较，定长数字比字符串省、且不会被大小写/拼写漂移破坏。
- **枚举映射用显式 code 的 `AttributeConverter`，禁止 `@Enumerated(EnumType.ORDINAL)`**：ORDINAL 的含义随枚举声明顺序变化，插入一个新厂商就会静默改变已有行的语义。显式 code 把数字钉死在源码里（§3.1）。
- **`config` 用 TEXT 存 JSON，不用 `jsonb`**：`jsonb` 需要 Hibernate 侧 `@JdbcTypeCode(SqlTypes.JSON)`，而本项目测试跑 H2（§1.5），两侧行为不一致；本层也没有任何 SQL 需要进 JSON 内部做过滤或建索引。TEXT + 自写 codec 在 PG 与 H2 上语义相同。
- **`name` 而非 `code` 做业务键**：用户在建配置时只会填展示名，不存在第二套人工可记的短标识。
- **删除 `enabled`**：一行是否存在与是否生效是两件事，生效与否完全由 `llm_active_binding` 决定，留一个 `enabled` 就会有两套真相。
- **删除 `builtin`**：随播种一起删除（§2.1）。内置与否属于产品叙事，不是数据。
- **删除 `api_key_ciphertext NOT NULL`**：本地推理（LM Studio / Ollama）确实不需要 key，是否必须 key 是厂商属性而非表属性，由 catalog（§3.1）与 Service 校验决定。列改为可空，并用 `ck_llm_key_pair` 保证密文与 nonce 成对出现。

### 1.3 指针表语义

`llm_active_binding` 是"每个 kind 当前用哪一行"的字典，四个 kind 恒定四行，主键即 `kind` —— 因此"同一 kind 同时只有一个生效"由主键约束保证，不依赖部分唯一索引（H2 不支持）。

- 允许 `llm_provider_config` 同一 kind 有多行，用户主动选择启用哪一行，**没有"备用/候选"这个概念**，非生效行只是存在。
- **无外键**，逻辑关联。删除生效中的配置时，把对应 `kind` 的 `binding_id` 置为 `NULL`（不阻止删除）。
- `binding_id` 可空，也覆盖了"全新库还没有任何配置"的初始状态。
- 悬垂指针不可能长期存在：写入 `binding_id` 前校验目标行存在且 kind 匹配，删除目标行时同事务内置空。即便如此仍不建外键，避免"先删子表再删主表"这类顺序约束泄漏到业务层。

### 1.4 迁移脚本

单文件 `V20261209__rebuild_llm_provider_config.sql`，命名沿用现有 `V<日期>__<描述>.sql`（当前最新为 `V20260906__task_attempt_fencing.sql`）。内容即 §1.1，无数据搬运。

生产/预发布若已有数据需人工确认后再执行 —— 本次按无数据处理（用户确认）。

### 1.5 H2 与 Flyway 的已知差异

测试环境 `application-unittest.yml` 用 H2 + `ddl-auto: create-drop`，且 `flyway.enabled: false`。即：**测试跑的是 Hibernate 生成的 schema，`V20261209` 脚本在测试里从不执行**。由此两条硬约束：

- `ck_llm_key_pair` 这类 CHECK 在测试中不存在（Hibernate 建表也不生成 CHECK）。相关不变量由 Service 层校验保证，测试断言不得依赖数据库约束。
- Entity 与迁移脚本必须手工保持对齐，这是本次改动最大的静默风险。实施时用 `@Table(uniqueConstraints = ...)` 显式声明 `(kind, name)` 唯一，让 H2 侧至少能测到重名冲突。

## 2. 启动期与播种

### 2.1 删除播种链路

删除 `LlmProviderBootstrapService`（其 `@PostConstruct seedProvidersIfNecessary()` 在 `count()==0` 时用 yaml 值写入 provider，并 `ensureGlobalSetting` 把 embedding provider 回退成 chat provider）。

启动后空库是合法状态：`llm_active_binding` 四行 `binding_id = NULL`，`llm_provider_config` 零行。所有 AI 业务入口返回 7006（§4）。

**实施补记**：本节初稿只写了"删除播种链路"，漏了另一处同样把 AI key 挡在启动期的地方——`QwenAsrService`（原 :118-124）与 `QwenTtsService`（原 :101-108）的 `@PostConstruct` 里各有一条 apiKey 空值硬校验，key 为空即抛异常阻断容器启动。这两处必须一并删除，否则"起来之后再配 AI key"这个目标不成立：删了播种、留了校验，启动仍然要求 yaml 里有 key。落地后这两个类不再有 `@PostConstruct`，ASR/TTS 的 url、key 与参数一律在调用时由 `LlmProviderRegistry.requireActive(ASR/TTS)` 从生效接入点解析（§3.5），未配置走 7006。这是设计阶段漏掉的一项，而非实现偏离。

### 2.2 加密密钥仍留在启动期

`APP_AI_CONFIG_ENCRYPTION_KEY` 保留为启动必填项。`ApiKeyEncryptionService.init()`（`@PostConstruct`，:35-39）在 `requireEncryptionKey`（application.yml:95 默认 `true`）且未配 key 时抛 `BusinessException`。

理由：它是解密已存密文的唯一材料，表里没有 key 版本列，落地后不可更换。若把它也改成"运行时页面配置"，就会出现"改了 key，库里所有密文永久解不开"且无提示的数据损坏。启动期失败是正确行为。

改进一处：现在这个启动失败复用 `PROVIDER_CONFIG_READ_FAILED`（"读取 Provider 配置失败"），对运维是误导文案，且这已是本次改造后**唯一**的启动硬门槛。新增 `PROVIDER_ENCRYPTION_KEY_MISSING(11012, "APP_AI_CONFIG_ENCRYPTION_KEY 未配置，无法解密已保存的 API Key")` 替代 :49、:55 两处。

### 2.3 yaml 清理

播种删除后，`app.ai.providers.*` 只剩"给 UI 预填的默认值"这一用途，而该职责移交 `ModelProviderCatalog`（§3.1）。因此：

- 从 `application-dev.yml`、`application-test.yml`、`application-pre.yml`、`application-prod.yml` 删除 `app.ai.default-provider`、`app.ai.default-embedding-provider`、`app.ai.embedding-dimensions`、`app.ai.providers.dashscope.*`、`app.ai.providers.lmstudio.*`。上一轮为分环境迁移而加的这批 key 随本次改造变成死配置，一并撤掉。
- `application.yml` 的预设 provider（`kimi` :113、`deepseek` :119、`glm` :125）同样删除，其 base-url 常量进 catalog。
- **必须同步删除 `application.yml:278` 与 `:292`** 的 `api-key: ${app.ai.providers.dashscope.api-key}`（ASR 与 TTS 的链式引用）。若只删 providers 段而留下引用，配置读起来像还生效，容易误判。
> **实施修正（终审 A-IMP-3 / 条目 33）**：原写"属性解析失败 → 启动直接报错"不成立。
> 全仓没有任何 `@ConfigurationProperties` 绑定 `app.voice-interview.qwen.*`
> （`VoiceInterviewProperties:21-67` 无 `qwen` 子树），Spring 的属性占位符是惰性解析，
> 这两条 `${app.ai.providers.dashscope.api-key}` 链是**死配置，永不解析**，删不删都不会启动失败。
> 删除仍是正确清理（避免误导），但它不是启动前置条件。
- 保留 `app.ai.security.*`、`app.ai.structured-*`、`app.ai.rag.*`、`app.ai.advisors.*` —— 与"用哪家模型"无关。
- `spring.ai.vectorstore.pgvector.dimensions: 1024`（application.yml:84）保留，它和 `vector_store.embedding public.vector(1024)` 绑定，注释已说明换环境不可改。

`LlmProviderProperties`（`common/config/`）随之裁剪：

- 删 `defaultProvider`(:14) / `defaultEmbeddingProvider`(:15) / `embeddingDimensions`(:16) / `providers`(:17) / `configYamlPath`(:19) / `configEnvPath`(:20)，以及内部类 `ProviderConfig`(:24-32)。
- 保留 `security`(:21)（§2.2）与 `advisors`(:18) —— `PromptSanitizer.java:120-121` 读 `advisors.promptSanitizerEnabled`，不属于本次范围。

### 2.4 落盘文件与 Docker volume

`LlmProviderConfigService` 现在会把改动写回 `${user.home}/.interview-guide/llm-providers.yml` 与 `llm-providers.env`（`mutateYamlText` :943、`updateEnvValue` :974/:1001、`writeAsrConfigToYaml` :909-924），**但没有任何代码读回这两个文件**——真相只在数据库。这是既有 bug 的根源：语音配置重启即丢，且明文 key 落进 `.env`。

本次改造删除这条写盘路径（连同 `ensureParentWritable` :105-106），配置持久化只有 `llm_provider_config` 一处。相应地：

- `docker-compose.server.yml` 删除 `app_llm_config:/root/.interview-guide` volume 与顶层 `volumes:` 声明。
- `README.md:534` 附近关于"运行时 provider 配置写入 `~/.interview-guide/`、建议挂载卷"的描述改掉——该说法与代码不符。

## 3. 代码结构

### 3.1 枚举与厂商目录

```java
public enum ProviderKind { CHAT(1), EMBEDDING(2), ASR(3), TTS(4); }
public enum ProviderCode { DASHSCOPE(1), OPENAI(2), DEEPSEEK(3), KIMI(4), GLM(5),
                           OLLAMA(6), LMSTUDIO(7), CUSTOM(99); }
```

各配一个 `AttributeConverter`，未知数字抛 `BusinessException` 而非回退到第一项。

`ModelProviderCatalog`（Java 常量类，取代播种配置）按厂商提供 UI 预填模板：

```java
record VendorTemplate(ProviderCode code, String label, String defaultBaseUrl,
                      boolean requiresApiKey, Set<ProviderKind> supportedKinds,
                      Map<ProviderKind, String> defaultModels) {}
```

枚举中每个厂商都要有模板项，否则前端选了厂商却拿不到默认 base-url。已知值取自现有 yaml：dashscope `https://dashscope.aliyuncs.com/compatible-mode/v1`、kimi `https://api.moonshot.cn/v1`、deepseek `https://api.deepseek.com`、glm `https://open.bigmodel.cn/api/coding/paas/v4`、lmstudio `http://localhost:1234/v1`（`requiresApiKey=false`）、ollama `http://localhost:11434/v1`（`requiresApiKey=false`）、openai `https://api.openai.com/v1`。`CUSTOM` 不给默认 base-url（空串，必填）。`defaultModels` 里的模型名只做预填建议，用户可改。

### 3.2 四个 kind 的配置类

```java
public sealed interface KindConfig permits ChatConfig, EmbeddingConfig, AsrConfig, TtsConfig {}

record ChatConfig(String model, Double temperature) {}
record EmbeddingConfig(String model, Integer dimensions) {}        // 无 @Min，值必须为 1024
record AsrConfig(String url, String model, String language, String format, Integer sampleRate,
                 Boolean enableTurnDetection, String turnDetectionType,
                 Float turnDetectionThreshold, Integer turnDetectionSilenceDurationMs) {}
record TtsConfig(String model, String voice, String format, Integer sampleRate, String mode,
                 String languageType, Float speechRate, Integer volume) {}
```

> **实施修正（终审 A-IMP-3 / 条目 34）**：本节初稿用 primitive（`int dimensions` + `@Min(1)`、
> `int sampleRate`、`boolean enableTurnDetection`、`int volume` 等），落地全是包装类型
> （`EmbeddingConfig:3` 的 `Integer dimensions` 无 `@Min`、`AsrConfig:6-12` 的
> `Integer/Boolean/Integer`、`TtsConfig:4-11` 的 `Integer`）。**可空性正是兜底代码存在的前提**：
> `QwenAsrService.resolveActiveAsr` 与 `QwenTtsService.resolveActiveTts` 在解析生效配置时把 null
> 补齐成删库前的 yaml 默认值，primitive 会让这些补齐失去意义并把拆箱 NPE 推到建连线程。
> 维度只允许 1024 的约束由 `KindConfigCodec.validate` 承担，不用 `@Min`。

**实施补记**：`AsrConfig.turnDetectionThreshold` 与 `TtsConfig.speechRate` 本节初稿写的是 `Double`，落地改为 `Float`。原因是 DashScope SDK 的 builder 形参就是 `Float`——`OmniRealtimeConfig.builder().turnDetectionThreshold(...)`（`QwenAsrService` 建连线程内）与 `QwenTtsRealtimeConfig.builder().speechRate(...)`（`QwenTtsService` 建连处）都直接吃 `Float`，声明成 `Double` 只会在调用点多一次 `floatValue()` 强转，把"谁定义精度"推到离 SDK 更近的地方。两个可空分量在 `resolveActiveAsr` / `resolveActiveTts` 里补齐为 `0.0f` / `1.0f`，与删除前的 yaml 默认值一致。空串口径：`KindConfigCodec.normalize` 在 `parse` 里把可选文本分量 trim 后为空的收成 null（ASR 的 `language`/`format`/`turnDetectionType`，TTS 的 `voice`/`format`/`mode`/`languageType`），因此读侧只需判 null；必填分量收成 null 后仍由 `validate` 拒绝。

一个 kind 一个类，字段与当前 `application.yml` 里对应的 yaml 键一一对应，便于后续按类型独立演进。

**不用 `AttributeConverter` 做 JSON 映射**：转换器只能看到被注解的列本身，拿不到同级的 `kind`，无法决定反序列化成哪个 record。改由 `KindConfigCodec` 承担：

```java
KindConfig parse(ProviderKind kind, String json);   // 读：FAIL_ON_UNKNOWN_PROPERTIES=false
String write(KindConfig config);                    // 写：按实际类型严格序列化
Class<?> typeOf(ProviderKind kind);
```

Entity 存 `String configJson`，`kind` 与 `config` 的实际类型不一致时抛 `PROVIDER_CONFIG_INVALID`。写严读宽：升级加字段时旧行仍能读出。

`EmbeddingConfig.dimensions` 与 `vector_store` 列维度（1024）不一致时直接拒绝保存，错误文案说明"改了要和 Flyway 迁移一起走"。

### 3.3 实体 / Repository / Service

- `LlmProviderEntity`：`id` 由 `String` 改 `Long`，新增 `kind` / `provider`（枚举 + converter）、`name`、`configJson`；删 `model` / `embeddingModel` / `embeddingDimensions` / `supportsEmbedding` / `temperature` / `enabled` / `builtin`。`@PrePersist` / `@PreUpdate` 维持时间戳。
- `LlmProviderRepository`：`JpaRepository<LlmProviderEntity, Long>`。
  > **实施修正（终审 A-IMP-3 / 条目 35）**：初稿要求 `findByKind` / `existsByBindingId`，
  > 实际落地是 `existsByKindAndName`（同 kind 重名判据，配合 `uk_llm_provider_kind_name`）、
  > `findAllByOrderByKindAscNameAsc`（列表按类型分组）与 `clearByBindingId`
  > （删行前把指向它的激活指针置 NULL，在 `LlmActiveBindingRepository` 上）。
  > 按 kind 取行不需要查询方法——激活指针 `LlmActiveBindingRepository.findByKind` 才是入口。
- `LlmActiveBindingEntity` / `Repository`：主键 `kind`，`bindingId` 可空。
- `LlmProviderConfigService`：承担 CRUD、启用切换、连通性测试、status 聚合；`@Transactional` 只在 Service 层。删除原 `createProvider`/`updateProvider` 中的 yaml/env 写盘分支。
- ~~保留 `ReentrantReadWriteLock`，但修正两处既有问题~~
  > **实施修正（终审 A-IMP-3 / 条目 36）**：`ReentrantReadWriteLock` 没有保留，而是**整体删除**
  > （`git grep ReentrantReadWriteLock app/src/main/java` = 0）。理由：写路径改成
  > "事务提交后 `registry.reload()`"（初稿两处问题之一，已落地为
  > `TransactionSynchronization.afterCommit`），读路径靠 `ConcurrentHashMap` +
  > `resolvedCache` 的 `bindingId + updatedAt` 快照自愈，锁只剩把网络调用圈进临界区的害处。
  > 现网无读写锁，`testProvider` / `testAsrConfig` 天然在锁外发 HTTP。
  - `testProvider`(:270) 与 `testAsrConfig`(:282) 不得在持锁期间发起网络调用；测试用的快照在锁内取、HTTP 在锁外发。
  - `registry.reload()` 不能早于事务提交（现 :404 在 `@Transactional` 内），改为 `TransactionSynchronization.afterCommit` 或移出事务方法。

### 3.4 Registry 解析与缓存

`LlmProviderRegistry` 新增：

```java
LlmProviderEntity resolveActive(ProviderKind kind);   // 仅内部使用；未配置 → BusinessException(AI_NOT_CONFIGURED)
ChatClient getChatClient();                            // 等价 resolveActive(CHAT)
EmbeddingModel getEmbeddingModel();                    // 不再回退到 chat provider
```

- 删除 `resolveDefaultProviderId` / `resolveDefaultEmbeddingProviderId`(:326-350) 的 yaml 回退，以及 `loadProviderOrThrow`(:352-369) 里 `IllegalArgumentException("Unknown LLM provider")`(:358) —— 改抛 7006，交给 `GlobalExceptionHandler` 的 `BusinessException` 分支(:33)。
- `createEmbeddingModel`(:242-263) 的 `supportsEmbedding`/`embeddingModel` 判空改为 `kind=EMBEDDING` 是否存在。
- ~~旧签名 `getChatClientOrDefault(provider)` 保留为按 `ProviderCode` 取指定配置~~
  > **实施修正（终审 A-IMP-3 / 条目 37）**：该签名**直接删除**，调用点 0 残留
  > （`git grep getChatClientOrDefault` 无命中）。保留它等于留一条绕过 `llm_active_binding`
  > 激活指针的后门，与判据 1「唯一入口是 registry 的无参方法」相冲突；
  > 按指定接入点取客户端的需求由设置页的连通性测试承担（它直接用行配置构造，不走 registry 缓存）。
- 缓存 key 用 `id + updatedAt`，不用 provider 字符串。否则删掉一行、新建复用同 id 时会命中旧的 ChatClient；`reload()`(:153-159) 清缓存的行为保持。

### 3.5 语音链路改造

`QwenAsrService` / `QwenTtsService` 从 `VoiceInterviewProperties.getAsr()/getTts()` 取参数，改为向 registry 取 `AsrConfig` / `TtsConfig`。`updateAsrConfig`/`updateTtsConfig` 及其 `VoiceInterviewProperties` 就地 mutate 全部删除。

留在 yaml 的语音参数（运行时调优，与"选哪个模型"无关）：`user-utterance-debounce-ms`、`min-silence-before-commit-ms`、`min-commit-chars`、`max-wait-for-continuation-ms`、`ai-question-max-chars`、`chunked-audio-enabled`、`tts-timeout-seconds`、`tts-connect-timeout-seconds`、`max-concurrent-tts-per-session`、`opening-audio-warmup-enabled`、`rate-limit.*`、`audio.*`、`context-compression.*`、`phase.*`。

迁入库的（即 `AsrConfig` / `TtsConfig` 字段）：`qwen.asr.{url,model,language,format,sample-rate,enable-turn-detection,turn-detection-*}` 与 `qwen.tts.{model,voice,format,sample-rate,mode,language-type,speech-rate,volume}`。注意 `audio.sample-rate: 16000` 与 `qwen.asr.sample-rate: 16000` 含义不同（前者是采集/编码，后者是送给 ASR 的 PCM），不要合并。

`voice-interview-opening.yml`（application.yml:30 optional import）不受影响。

### 3.6 API 契约

`llmprovider/controller/LlmProviderController.java`（`/api/llm-provider`）：

| 方法 | 用途 |
|---|---|
| `GET /configs?kind=` | 列表，按 kind 分组 |
| `POST /configs` | 新建 |
| `PUT /configs/{id}` | 更新（`apiKey` 传空 = 不改，传值 = 重加密） |
| `DELETE /configs/{id}` | 删除；若生效则同事务置空指针 |
| `PUT /active` | `{kind, id|null}` 切换启用 |
| `POST /configs/{id}/test` | 连通性测试（chat/embedding 打 models 或 embed，asr/tts 建 WS 握手） |
| `GET /status` | 四个 kind 的配置状态，见 §4.4 |
| `GET /catalog` | 厂商预填模板 |

删除的端点：`PUT /default-provider`、`PUT /default-embedding-provider`、`GET|PUT /voice/asr`、`GET|PUT /voice/tts`、`POST /voice/asr/test`（并入统一的 `PUT /active` + `POST /configs/{id}/test`）。

DTO：

```java
record ProviderConfigDTO(Long id, ProviderKind kind, ProviderCode provider, String name,
                         String baseUrl, String maskedApiKey, boolean active, KindConfig config)
record SaveProviderConfigRequest(ProviderKind kind, ProviderCode provider, String name,
                                 String baseUrl, String apiKey, KindConfig config)
```

`maskedApiKey` 沿用现有脱敏格式。响应继续走 `Result<T>`，不外泄 Entity。

## 4. 错误契约与前端

### 4.1 新错误码

`ErrorCode` 7xxx 段新增 `AI_NOT_CONFIGURED(7006, "AI服务未配置")`。放在 7xxx 而非 11xxx，因为前端要区分"配好了但调用失败"（7001/7003/7004 → 让用户重试）与"还没配"（7006 → 引导去设置页）。业务侧抛法：`throw new BusinessException(ErrorCode.AI_NOT_CONFIGURED, "尚未配置" + kind.label() + "服务，请先在设置页完成配置")`。

同段调整：

- `PROVIDER_ALREADY_EXISTS(11002)` 复用给 `(kind, name)` 重名，文案改"同一类型下名称已存在"。
- 占用空位新增 `PROVIDER_CONFIG_INVALID(11003, "模型参数与类型不匹配")`。
- 删除 `PROVIDER_DEFAULT_CANNOT_DELETE(11007)`（删除生效配置不再被阻止）。
- 删除 `VOICE_CONFIG_READ_FAILED(11009)` / `VOICE_CONFIG_WRITE_FAILED(11010)` / `VOICE_CONFIG_TEST_FAILED(11011)`，其调用点随语音端点一起消失。
- 新增 `PROVIDER_ENCRYPTION_KEY_MISSING(11012)`，见 §2.2。

### 4.2 入口拒绝清单

新增 `AiAvailabilityGuard.require(ProviderKind...)`，在各 Controller 委托 Service 前调用：

| 端点 | 需要的 kind |
|---|---|
| `/api/resumes/upload`、`/api/resumes/{id}/reanalyze` | CHAT |
| `/api/knowledgebase/upload`、`/api/knowledgebase/{id}/revectorize` | EMBEDDING |
| `/api/knowledgebase/query`、`/api/knowledgebase/query/stream` | CHAT + EMBEDDING |
| `/api/knowledgebase/{id}/questions/generate` | CHAT |
| `/api/rag-chat/sessions` | CHAT + EMBEDDING |
| `/api/interview/sessions` | CHAT |
| `/api/interviewschedule/parse` | CHAT |
| `/api/voice-interview/sessions` | CHAT + ASR + TTS |
| `/api/voice-interview/sessions/{id}/evaluation` | CHAT |

语音这条必须挡在建会话的 HTTP 请求上，而不是等 `/ws/voice-interview/{sessionId}` 握手、开始录音后才发现 ASR 无 key —— 后者只表现为"连接断开"，用户无法归因。

### 4.3 异步消费者

窗口仍在：任务入队后配置被删。`AbstractStreamConsumer` 现对一切异常重试至 `MAX_RETRY_COUNT`（:133-142），"没配 key"也要烧完三轮重试才失败。改法：基类加 `protected boolean isNonRetryable(Exception e)`（默认 `false`），命中 `AI_NOT_CONFIGURED` 返回 `true` → 直接 `markFailed` + 写明"AI 服务未配置"，不 `retryMessage`。各消费者业务方法不改。

### 4.4 status 契约

`GET /api/llm-provider/status` 按 kind 返回对象而非四个布尔，多给 `name` / `model` 供横幅文案，也让 §5 的验收有明确断言目标：

```json
{
  "chat":      {"configured": true,  "provider": "DASHSCOPE", "name": "百炼对话", "model": "qwen4-max"},
  "embedding": {"configured": false},
  "asr":       {"configured": true,  "provider": "DASHSCOPE", "name": "百炼实时语音", "model": "qwen3-asr-flash-realtime"},
  "tts":       {"configured": false}
}
```

`configured = true` 的判据是完整链路：指针行存在且 `binding_id` 非空 → 目标行存在、`kind` 与指针一致、`base_url` 非空、且（该行 `provider` 在 catalog 中 `requiresApiKey=true` 时）密文非空。与 `resolveActive` 共用同一实现，避免"横幅说已配置、一调用就 7006"。

### 4.5 前端

1. **保留错误码**：`frontend/src/api/request.ts:113-129` 现在 `Promise.reject(new Error(result.message))` 丢弃了 `code`。改为自定义 `ApiError extends Error { code: number }`，`message` 语义不变，现有页面 catch 逻辑无需改动。
2. **全局 toast**：项目无 toast 库，也无全局 Provider（`SettingsPage.tsx:200-206` 只是页面内 `useState`）。新增 `frontend/src/components/Toast.tsx` + `ToastProvider`（约 40 行，Tailwind + `lucide-react`，不引依赖）挂在 `App.tsx`；新增 `frontend/src/utils/toastBus.ts`（约 20 行事件发射器）解耦 api 层与 React context。拦截器遇到 7006 → `toastBus.error(msg, {action: {label: "去设置", to: "/settings?kind=chat"}})`。其它 code 行为不变。
3. **入口预检**：`useAiStatus()` hook，`Layout.tsx` 挂载时拉一次存入 context，设置页保存/切换启用后调 `refresh()`。未配置时：上传按钮 `disabled` + 页面顶部横幅"对话模型未配置 / 当前：百炼 qwen4-max"，点击直达设置页对应分组。接入页面：`UploadPage`、`KnowledgeBaseUploadPage`、`InterviewSchedulePage`、面试与语音入口。纯浏览页（历史、报告查看）不接。跳转锚点：`frontend/src/constants/routes.ts` 的 `ROUTES` 目前**没有** settings 项（`/settings` 只写死在 `App.tsx:245`），需补 `settings: '/settings'` 与 `settingsFor: (kind) => \`/settings?kind=${kind}\``，toast 与横幅统一用常量而非字面量。
4. **设置页改造**：配置列表按 kind 分四组，每组一个"启用"单选（取代现有两个"设为默认"下拉）；列表为空时显示引导卡（说明四步 + 新建按钮）；`provider` 下拉来自 `/catalog`，选定后预填 `base_url` 与 `model`；ASR/TTS 两个编辑弹窗并入统一的按 kind 编辑表单。

## 5. 测试

### 5.1 后端单测（无容器，JUnit 5 + Mockito + AssertJ，中文 `@DisplayName`）

- `KindConfigCodecTest`：四 kind 写入/读回往返；含未知字段 JSON 读回不失败；`TtsConfig` 的 JSON 存入 `kind=CHAT` → `PROVIDER_CONFIG_INVALID`；`EmbeddingConfig.dimensions != 1024` → 拒绝且文案提及 vector 列维度。
- `ProviderKindTest` / `ProviderCodeTest`：显式 code 往返；未知 code 抛 `BusinessException` 而非回退首项。
- `AiAvailabilityGuardTest`：未配置时四个 kind 各自抛 7006，message 含中文用途名。
- `LlmProviderRegistryResolveActiveTest`：指针缺失 / `binding_id=null` / 指针悬垂 / kind 不匹配 / `base_url` 空 / 密文 null → 六条均断言 7006；有效指针 → 返回模型实例；删后重建同 id → 不复用旧缓存。
- `AbstractStreamConsumer` 补测：`processBusiness` 抛 7006 → `markFailed` 且不调 `retryMessage`；抛 7001 → 仍重试。

### 5.2 Repository 与事务（H2 + unittest profile）

切换启用（非生效行不动、指针换 id）、删除生效配置 → `binding_id` 置空、同 kind 重名 → 11002。断言不依赖 CHECK 约束（§1.5）。

### 5.3 Flyway 迁移验证（手工，部署前 checklist 第 1 项）

因测试不跑 Flyway，迁移只能对一次性 PostgreSQL 验证：起临时 `pgvector` 容器，按序执行 `app/src/main/resources/db/migration/*.sql`，再 `\d llm_provider_config`、`\d llm_active_binding` 核对列类型、唯一约束、以及四行指针初始 `binding_id IS NULL`。产出那段 `\d` 输出贴进 PR 描述。CI 不覆盖此项。

### 5.4 前端

沿用现有 `node --test src/**/*.test.ts` 纯逻辑测试惯例（`package.json` 已有 6 条），不引新框架：

- `src/api/apiError.test.ts`：拦截器把 `code` 带到 rejection、`message` 不被吞、非 7006 行为不变。
- `src/pages/aiStatus.test.ts`：status 响应 → "按钮是否禁用 / 横幅文案"的纯函数。
- `e2e/ai-not-configured.spec.ts`（Playwright）：`page.route` 打桩 `/api/llm-provider/status` 返回未配置，断言上传页横幅出现且上传按钮不可用。打桩使其不依赖后端是否配 key，可在本机跑。

### 5.5 回归面

17 个现有测试文件引用 `LlmProviderRegistry` / `LlmProviderProperties` / `getChatClientOrDefault`。其中 `LlmProviderRegistryTest`、`LlmProviderConfigServiceTest`、`LlmProviderControllerTest`、`LlmProviderEmbeddingConfigTest` 重写（Entity 与端点形状均变）；`voiceinterview` 下 7 个文件受 ASR/TTS 配置来源迁移影响；`DashscopeLlmServiceTest` 若靠 yaml 注入需改。`application-unittest.yml` 与 `application-rag-eval.yml` 删掉上一轮补的 `providers.dashscope.*` 骨架。

底线命令：`./gradlew :app:test --no-daemon`、`cd frontend && pnpm run build`。

## 6. 改动清单

**删除**：`LlmProviderBootstrapService`；`LlmProviderConfigService` 的 yaml/env 写盘分支与语音专用方法；`llm_global_setting` 表与实体；4 个语音端点；`ErrorCode` 的 11007/11009/11010/11011；各 profile 的 `app.ai.providers.*`；`docker-compose.server.yml` 的 `app_llm_config` volume。

**新增**：迁移 `V20261209`；`ProviderKind` / `ProviderCode` + 两个 converter；`ModelProviderCatalog`；`KindConfig` 及 4 个 record + `KindConfigCodec`；`LlmActiveBindingEntity` / `Repository`；`AiAvailabilityGuard`；`GET /status` / `GET /catalog`；`Toast.tsx` / `toastBus.ts` / `useAiStatus`；5 个后端测试类 + 2 个前端测试。

**修改**：`LlmProviderEntity` / `Repository` / `ConfigService` / `Registry`；`QwenAsrService` / `QwenTtsService`；9 个业务 Controller 的入口 guard；`AbstractStreamConsumer`；`application*.yml`；`SettingsPage.tsx` / `request.ts` / `App.tsx` / `Layout.tsx` / `api/llmProvider.ts` / `types/`；`README.md`。

## 7. 部署与验证顺序

1. 备份（或直接清空）目标库；执行迁移前确认 `llm_provider_config` 无需要保留的数据。
2. §5.3 手工迁移验证，核对 schema。
3. 部署镜像（`SPRING_PROFILES_ACTIVE` 选 test/pre/prod，四个 profile 都在 jar 内）。启动只需 `APP_AI_CONFIG_ENCRYPTION_KEY`；PG / Redis / RustFS 连接仍按 §2.3 清理后的 profile 配置。
4. 打开设置页，依次新建并启用 CHAT、EMBEDDING、ASR、TTS 四类配置。
5. 验收：`GET /api/llm-provider/status` 四项 `configured: true`；`model` 字段与库里 `config` JSON 一致；重启后 `status` 不变（验证不再依赖落盘文件）。
6. 负向：删除 EMBEDDING 配置后再上传知识库文档，应得到 7006 + toast"去设置"，且 `status.embedding.configured` 转 false。

## 8. 已知取舍

- `resolveActive` 每次解析指针 + 读一行（客户端实例本身按 `id + updatedAt` 缓存，见 §3.4，所以重复解析只多一次单行查询）：量级下无需给指针加缓存层；真实瓶颈在 LLM 调用本身。
- 会话表的 `llm_provider VARCHAR(50)`（`interview_session` / `voice_interview_session`，实体默认值 `"dashscope"`）保持不动，仍存厂商名 `ProviderCode.name()`，不改成 BIGINT 引用。它只是报告展示用的标签，改成配置行 id 要连带动导出与历史数据，收益不匹配。代价：会话记录看不出具体用了哪个模型（`model` 未被记录）。
- `config` 用 TEXT 而非 `jsonb`：放弃数据库侧 JSON 查询能力，换 PG/H2 行为一致。目前无按 JSON 内字段过滤的需求。
- 指针表不建外键：换来删除顺序自由，代价是悬垂指针只能靠 Service 层不变量防守，若将来出现绕过 Service 的写入路径就会失效。
