# AI 模型接入点 kind 分型与页面配置 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把 `llm_provider_config` 重建为按 `kind`（CHAT/EMBEDDING/ASR/TTS）分型的模型接入点表，取消启动期播种，改为页面配置；未配置时业务入口返回 `AI_NOT_CONFIGURED`，前端 toast 引导去设置页。

**Architecture:** 一张 `llm_provider_config` + 一张 `llm_active_binding` 指针表承载"每个 kind 当前用哪一行"；类型专属参数以 JSON 存 `config` 列，由 `KindConfigCodec` 按 kind 映射到四个 sealed record。`LlmProviderRegistry` 不再按 provider 字符串取客户端，而是解析激活指针，并把解析结果同时供 `AiAvailabilityGuard`（入口拒绝）、`GET /status`（前端预检）与语音服务使用，三者共用同一判据。

**Tech Stack:** Spring Boot 4.1.0 / Java 25 / Spring AI 2.0.0 / JPA + Flyway（PostgreSQL 侧）/ Jackson 3（`tools.jackson.*`）/ JUnit 5 + Mockito + AssertJ / React 18 + TypeScript + Vite / Playwright。

**Spec:** `docs/superpowers/specs/2026-12-09-ai-provider-kind-config-design.md`

## Global Constraints

- 后端代码 2 空格缩进、无通配符导入、避免内联全限定类名、构造器注入。
- 业务失败必须 `throw new BusinessException(ErrorCode.XXX, "描述")`；禁止 `RuntimeException`。
- 对外响应统一 `Result<T>`；`@RestController` 各端点保留 `@RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = N)`。
- `@Transactional` 只放 Service 层；LLM / S3 / 外部 HTTP 不得进事务。
- 不新增任何后端或前端依赖（toast 用 Tailwind + `lucide-react` 自写）。
- Jackson 一律用 `tools.jackson.*`（项目为 Jackson 3），异常类型 `tools.jackson.core.JacksonException`。
- 测试类用中文 `@DisplayName`，分组用 `@Nested`。
- 验证命令：后端 `./gradlew :app:test --no-daemon`，前端 `cd frontend && pnpm run build`。
- **执行环境限制**：当前部署环境连不上 PostgreSQL / Redis / RustFS，且不允许启动应用。因此每个任务的验证只跑到 `./gradlew :app:compileJava` 与不依赖外部服务的单元测试；涉及真实数据库与运行期验收的步骤集中在 Task 16 的人工清单，不得在中间任务里"顺手启动 bootRun"。
- 迁移脚本 `V20261209` 在单元测试中**不会执行**（`app/src/test/resources/application-unittest.yml:24` `flyway.enabled: false`，schema 来自 Hibernate `create-drop`）。不要试图用 H2 测试证明迁移正确。

## 文件结构

**新增（后端）**

| 路径 | 职责 |
|---|---|
| `app/src/main/java/interview/guide/modules/llmprovider/model/ProviderKind.java` | 模型类型枚举 + 中文名 |
| `.../model/ProviderCode.java` | 厂商枚举 |
| `.../model/ProviderKindConverter.java` | `ProviderKind` ↔ SMALLINT（显式 code） |
| `.../model/ProviderCodeConverter.java` | `ProviderCode` ↔ SMALLINT |
| `.../model/KindConfig.java` | sealed interface，四个 record 的公共契约 |
| `.../model/ChatConfig.java` `EmbeddingConfig.java` `AsrConfig.java` `TtsConfig.java` | 每个 kind 一个配置类 |
| `.../model/KindConfigCodec.java` | `kind` + JSON 双向映射与按类型校验 |
| `.../model/ModelProviderCatalog.java` | 厂商模板（默认 base-url / 支持 kind / 是否需要 key） |
| `.../model/LlmActiveBindingEntity.java` | 激活指针行 |
| `.../repository/LlmActiveBindingRepository.java` | 指针读写 |
| `.../service/AiAvailabilityGuard.java` | 入口拒绝 |
| `.../dto/ProviderConfigDTO.java` `SaveProviderConfigRequest.java` `UpdateProviderConfigRequest.java` `ActivateRequest.java` `AiStatusResponse.java` `KindStatus.java` `VendorTemplateDTO.java` | 新 API 契约 |
| `app/src/main/resources/db/migration/V20261209__rebuild_llm_provider_config.sql` | 重建两表 |

**删除（后端）**：`model/LlmGlobalSettingEntity.java`、`repository/LlmGlobalSettingRepository.java`、`service/LlmProviderBootstrapService.java`、`dto/ProviderDTO.java`、`dto/CreateProviderRequest.java`、`dto/UpdateProviderRequest.java`、`dto/DefaultProviderDTO.java`、`dto/AsrConfigDTO.java`、`dto/AsrConfigRequest.java`、`dto/TtsConfigDTO.java`、`dto/TtsConfigRequest.java`。

**修改（后端）**：`common/ai/LlmProviderRegistry.java`、`common/config/LlmProviderProperties.java`、`common/exception/ErrorCode.java`、`common/exception/GlobalExceptionHandler.java`（无需改，仅确认走 `BusinessException` 分支）、`common/async/AbstractStreamConsumer.java`、`modules/llmprovider/service/LlmProviderConfigService.java`、`modules/llmprovider/service/ApiKeyEncryptionService.java`、`modules/llmprovider/controller/LlmProviderController.java`、`modules/voiceinterview/service/QwenAsrService.java`、`modules/voiceinterview/service/QwenTtsService.java`、`modules/voiceinterview/config/VoiceInterviewProperties.java`、`common/config/LlmEmbeddingConfig.java`、9 个业务 Controller、`application.yml` 与 4 个 profile yml、`docker-compose.server.yml`、`README.md`。

**前端**：新增 `components/Toast.tsx`、`utils/toastBus.ts`、`hooks/useAiStatus.ts`、`pages/aiStatus.ts`；重写 `types/llmProvider.ts`、`api/llmProvider.ts` 与 `pages/SettingsPage.tsx` 的配置区；修改 `api/request.ts`、`main.tsx`、`components/Layout.tsx`、`constants/routes.ts`、`pages/UploadPage.tsx`、`pages/KnowledgeBaseUploadPage.tsx`、`pages/InterviewSchedulePage.tsx`。

**测试新增**：`ProviderKindAndCodeTest`、`KindConfigCodecTest`、`ModelProviderCatalogTest`、`LlmProviderRegistryResolveTest`、`AiAvailabilityGuardTest`、`LlmProviderConfigServiceTest`（重写）、`LlmProviderControllerTest`（重写）、`AbstractStreamConsumerRetryTest`、`QwenAsrConfigResolveTest`；前端 `api/apiError.test.ts`、`pages/aiStatus.test.ts`、`e2e/ai-not-configured.spec.ts`。

---

## 阶段一：领域词汇（纯新增，不碰既有代码）

### Task 1: ProviderKind / ProviderCode 枚举与 JPA 转换器

**Files:**
- Create: `app/src/main/java/interview/guide/modules/llmprovider/model/ProviderKind.java`
- Create: `app/src/main/java/interview/guide/modules/llmprovider/model/ProviderCode.java`
- Create: `app/src/main/java/interview/guide/modules/llmprovider/model/ProviderKindConverter.java`
- Create: `app/src/main/java/interview/guide/modules/llmprovider/model/ProviderCodeConverter.java`
- Test: `app/src/test/java/interview/guide/modules/llmprovider/model/ProviderKindAndCodeTest.java`

**Interfaces:**
- Consumes: 无
- Produces: `ProviderKind.CHAT|EMBEDDING|ASR|TTS`，`short code()`、`String label()`、`static ProviderKind fromCode(Short)`；`ProviderCode.DASHSCOPE|OPENAI|DEEPSEEK|KIMI|GLM|OLLAMA|LMSTUDIO|CUSTOM`，`short code()`、`static ProviderCode fromCode(Short)`；两个 `AttributeConverter<X, Short>`。

- [ ] **Step 1: 写失败的测试**

```java
package interview.guide.modules.llmprovider.model;

import interview.guide.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Provider 枚举与数据库编码映射")
class ProviderKindAndCodeTest {

  @Nested
  @DisplayName("模型类型 kind")
  class Kind {

    @Test
    @DisplayName("编码固定为 1/2/3/4，新增枚举不得占用已用编码")
    void codesAreStable() {
      assertThat(ProviderKind.CHAT.code()).isEqualTo((short) 1);
      assertThat(ProviderKind.EMBEDDING.code()).isEqualTo((short) 2);
      assertThat(ProviderKind.ASR.code()).isEqualTo((short) 3);
      assertThat(ProviderKind.TTS.code()).isEqualTo((short) 4);
    }

    @Test
    @DisplayName("中文名用于错误提示文案")
    void labelsAreHumanReadable() {
      assertThat(ProviderKind.CHAT.label()).isEqualTo("对话");
      assertThat(ProviderKind.EMBEDDING.label()).isEqualTo("向量");
      assertThat(ProviderKind.ASR.label()).isEqualTo("语音识别");
      assertThat(ProviderKind.TTS.label()).isEqualTo("语音合成");
    }

    @Test
    @DisplayName("未知编码抛业务异常，不回退到第一项")
    void unknownCodeThrows() {
      assertThatThrownBy(() -> ProviderKind.fromCode((short) 99))
          .isInstanceOf(BusinessException.class)
          .hasMessageContaining("99");
      assertThatThrownBy(() -> ProviderKind.fromCode(null))
          .isInstanceOf(BusinessException.class);
    }
  }

  @Nested
  @DisplayName("厂商 provider")
  class Code {

    @Test
    @DisplayName("CUSTOM 占用 99，其余按设计文档编码")
    void codesAreStable() {
      assertThat(ProviderCode.DASHSCOPE.code()).isEqualTo((short) 1);
      assertThat(ProviderCode.OPENAI.code()).isEqualTo((short) 2);
      assertThat(ProviderCode.DEEPSEEK.code()).isEqualTo((short) 3);
      assertThat(ProviderCode.KIMI.code()).isEqualTo((short) 4);
      assertThat(ProviderCode.GLM.code()).isEqualTo((short) 5);
      assertThat(ProviderCode.OLLAMA.code()).isEqualTo((short) 6);
      assertThat(ProviderCode.LMSTUDIO.code()).isEqualTo((short) 7);
      assertThat(ProviderCode.CUSTOM.code()).isEqualTo((short) 99);
    }

    @Test
    @DisplayName("每个 kind 编码都能往返")
    void roundTrip() {
      for (ProviderCode code : ProviderCode.values()) {
        assertThat(ProviderCode.fromCode(code.code())).isEqualTo(code);
      }
    }
  }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `./gradlew :app:test --tests "interview.guide.modules.llmprovider.model.ProviderKindAndCodeTest" --no-daemon`
Expected: 编译失败 `package ... model does not exist` 或 `cannot find symbol ProviderKind`。

- [ ] **Step 3: 写两个枚举**

`ProviderKind.java`：

```java
package interview.guide.modules.llmprovider.model;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;

/** 模型类型。编码写库（SMALLINT），改动必须与 V20261209 迁移一起评估。 */
public enum ProviderKind {

  CHAT((short) 1, "对话"),
  EMBEDDING((short) 2, "向量"),
  ASR((short) 3, "语音识别"),
  TTS((short) 4, "语音合成");

  private final short code;
  private final String label;

  ProviderKind(short code, String label) {
    this.code = code;
    this.label = label;
  }

  public short code() {
    return code;
  }

  public String label() {
    return label;
  }

  public static ProviderKind fromCode(Short code) {
    if (code != null) {
      for (ProviderKind kind : values()) {
        if (kind.code == code) {
          return kind;
        }
      }
    }
    throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID, "未知的模型类型编码: " + code);
  }
}
```

`ProviderCode.java`：

```java
package interview.guide.modules.llmprovider.model;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;

/** 厂商。编码写库（SMALLINT）；作废的编码不得复用。 */
public enum ProviderCode {

  DASHSCOPE((short) 1),
  OPENAI((short) 2),
  DEEPSEEK((short) 3),
  KIMI((short) 4),
  GLM((short) 5),
  OLLAMA((short) 6),
  LMSTUDIO((short) 7),
  CUSTOM((short) 99);

  private final short code;

  ProviderCode(short code) {
    this.code = code;
  }

  public short code() {
    return code;
  }

  public static ProviderCode fromCode(Short code) {
    if (code != null) {
      for (ProviderCode provider : values()) {
        if (provider.code == code) {
          return provider;
        }
      }
    }
    throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID, "未知的厂商编码: " + code);
  }
}
```

- [ ] **Step 4: 写两个转换器**

用 `Short` 而非 `Integer` 作为数据库类型，Hibernate 会直接映射到 SMALLINT，省掉 `columnDefinition`，PG 与 H2 两侧一致。

`ProviderKindConverter.java`：

```java
package interview.guide.modules.llmprovider.model;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter(autoApply = false)
public class ProviderKindConverter implements AttributeConverter<ProviderKind, Short> {

  @Override
  public Short convertToDatabaseColumn(ProviderKind attribute) {
    return attribute == null ? null : attribute.code();
  }

  @Override
  public ProviderKind convertToEntityAttribute(Short dbData) {
    return ProviderKind.fromCode(dbData);
  }
}
```

`ProviderCodeConverter.java` 同形，把 `ProviderKind` 换成 `ProviderCode`、`ProviderKind.fromCode` 换成 `ProviderCode.fromCode`。

- [ ] **Step 5: 运行测试确认通过**

Run: `./gradlew :app:test --tests "interview.guide.modules.llmprovider.model.ProviderKindAndCodeTest" --no-daemon`
Expected: PASS（4 个测试）

- [ ] **Step 6: 提交**

```bash
git add app/src/main/java/interview/guide/modules/llmprovider/model/ProviderKind.java \
        app/src/main/java/interview/guide/modules/llmprovider/model/ProviderCode.java \
        app/src/main/java/interview/guide/modules/llmprovider/model/ProviderKindConverter.java \
        app/src/main/java/interview/guide/modules/llmprovider/model/ProviderCodeConverter.java \
        app/src/test/java/interview/guide/modules/llmprovider/model/ProviderKindAndCodeTest.java
git commit -m "feat(llm): 增加模型类型与厂商枚举及 SMALLINT 转换器"
```

### Task 2: KindConfig 四类型与 JSON 编解码

**Files:**
- Create: `.../model/KindConfig.java`
- Create: `.../model/ChatConfig.java`
- Create: `.../model/EmbeddingConfig.java`
- Create: `.../model/AsrConfig.java`
- Create: `.../model/TtsConfig.java`
- Create: `.../model/KindConfigCodec.java`
- Test: `app/src/test/java/interview/guide/modules/llmprovider/model/KindConfigCodecTest.java`

**Interfaces:**
- Consumes: `ProviderKind`（Task 1）、`ErrorCode.PROVIDER_CONFIG_INVALID`（Task 1 已在用，本任务在 `ErrorCode.java` 补定义，见 Step 3）
- Produces: `KindConfig`（sealed，含 `String model()`）；`ChatConfig(String model, Double temperature)`、`EmbeddingConfig(String model, Integer dimensions)`、`AsrConfig(String url, String model, String language, String format, Integer sampleRate, Boolean enableTurnDetection, String turnDetectionType, Double turnDetectionThreshold, Integer turnDetectionSilenceDurationMs)`、`TtsConfig(String model, String voice, String format, Integer sampleRate, String mode, String languageType, Double speechRate, Integer volume)`；`KindConfigCodec.parse(ProviderKind, String): KindConfig`、`.write(KindConfig): String`、`.typeOf(ProviderKind): Class<? extends KindConfig>`；常量 `EmbeddingConfig.VECTOR_STORE_DIMENSIONS = 1024`。

- [ ] **Step 1: 写失败的测试**

```java
package interview.guide.modules.llmprovider.model;

import interview.guide.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("模型类型配置的 JSON 编解码")
class KindConfigCodecTest {

  private final KindConfigCodec codec = new KindConfigCodec(new ObjectMapper());

  @Nested
  @DisplayName("按 kind 选择目标类型")
  class TypeMapping {

    @Test
    @DisplayName("对话配置往返")
    void chatRoundTrip() {
      ChatConfig config = new ChatConfig("qwen4-max", 0.3);
      String json = codec.write(config);
      assertThat(codec.parse(ProviderKind.CHAT, json)).isEqualTo(config);
    }

    @Test
    @DisplayName("向量配置往返")
    void embeddingRoundTrip() {
      EmbeddingConfig config = new EmbeddingConfig("text-embedding-v3", 1024);
      assertThat(codec.parse(ProviderKind.EMBEDDING, codec.write(config))).isEqualTo(config);
    }

    @Test
    @DisplayName("ASR 配置往返")
    void asrRoundTrip() {
      AsrConfig config = new AsrConfig("wss://dashscope.aliyuncs.com/api-ws/v1/realtime",
          "qwen3-asr-flash-realtime", "zh", "pcm", 16000, true, "server_vad", 0.0f, 2000);
      assertThat(codec.parse(ProviderKind.ASR, codec.write(config))).isEqualTo(config);
    }

    @Test
    @DisplayName("TTS 配置往返")
    void ttsRoundTrip() {
      TtsConfig config = new TtsConfig("qwen3-tts-flash-realtime", "Cherry", "pcm",
          24000, "commit", "Chinese", 1.0f, 60);
      assertThat(codec.parse(ProviderKind.TTS, codec.write(config))).isEqualTo(config);
    }
  }

  @Nested
    @DisplayName("宽松读、严格校验")
  class Validation {

    @Test
    @DisplayName("多余的未知字段不破坏读取，便于后续加字段")
    void ignoresUnknownFields() {
      String json = """
          {"model":"qwen4-max","temperature":0.2,"futureKnob":"x"}""";
      assertThat(codec.parse(ProviderKind.CHAT, json))
          .isEqualTo(new ChatConfig("qwen4-max", 0.2));
    }

    @Test
    @DisplayName("类型与 kind 不一致时拒绝")
    void rejectsKindMismatch() {
      String ttsJson = codec.write(new TtsConfig("m", "Cherry", "pcm", 24000,
          "commit", "Chinese", 1.0f, 60));
      assertThatThrownBy(() -> codec.parse(ProviderKind.CHAT, ttsJson))
          .isInstanceOf(BusinessException.class)
          .hasMessageContaining("对话");
    }

    @Test
    @DisplayName("缺少必填字段时给出字段名")
    void rejectsMissingModel() {
      assertThatThrownBy(() -> codec.parse(ProviderKind.CHAT, "{}"))
          .isInstanceOf(BusinessException.class)
          .hasMessageContaining("model");
    }

    @Test
    @DisplayName("向量维度必须与 vector_store 列一致")
    void rejectsUnexpectedDimensions() {
      assertThatThrownBy(() -> codec.parse(ProviderKind.EMBEDDING,
          "{\"model\":\"text-embedding-v3\",\"dimensions\":768}"))
          .isInstanceOf(BusinessException.class)
          .hasMessageContaining("1024");
    }

    @Test
    @DisplayName("空配置对象视为未配置")
    void rejectsBlankJson() {
      assertThatThrownBy(() -> codec.parse(ProviderKind.CHAT, null))
          .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("model() 让上层无需知道具体类型即可取模型名")
    void exposesModelAccessor() {
      KindConfig config = codec.parse(ProviderKind.EMBEDDING,
          "{\"model\":\"text-embedding-v3\",\"dimensions\":1024}");
      assertThat(config.model()).isEqualTo("text-embedding-v3");
    }
  }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `./gradlew :app:test --tests "interview.guide.modules.llmprovider.model.KindConfigCodecTest" --no-daemon`
Expected: 编译失败，`cannot find symbol KindConfigCodec`。

- [ ] **Step 3: 补错误码**

`app/src/main/java/interview/guide/common/exception/ErrorCode.java`，在 7xxx 段的 `AI_RATE_LIMIT_EXCEEDED(7005, ...)`（:61）之后补逗号并插入：

```java
    AI_RATE_LIMIT_EXCEEDED(7005, "AI服务调用频率超限"),
    AI_NOT_CONFIGURED(7006, "AI服务未配置"),
```

在 11xxx 段占用现有空位 `11003`（`PROVIDER_ALREADY_EXISTS(11002)` 与 `PROVIDER_CONFIG_READ_FAILED(11004)` 之间）：

```java
    PROVIDER_ALREADY_EXISTS(11002, "LLM Provider 已存在"),
    PROVIDER_CONFIG_INVALID(11003, "模型参数与类型不匹配"),
```

本任务只加这两个；其余错误码增删在 Task 6 一并处理。

- [ ] **Step 4: 写 sealed 接口与四个 record**

`KindConfig.java`：

```java
package interview.guide.modules.llmprovider.model;

/** 各模型类型专属参数的公共契约；新增类型需同时扩展 permits 列表。 */
public sealed interface KindConfig permits ChatConfig, EmbeddingConfig, AsrConfig, TtsConfig {

  /** 四种配置都有模型名，状态接口据此展示。 */
  String model();
}
```

`ChatConfig.java`：

```java
package interview.guide.modules.llmprovider.model;

public record ChatConfig(String model, Double temperature) implements KindConfig {
}
```

`EmbeddingConfig.java`：

```java
package interview.guide.modules.llmprovider.model;

public record EmbeddingConfig(String model, Integer dimensions) implements KindConfig {

  /** 与 V1__init_schema.sql 的 public.vector(1024) 及 spring.ai.vectorstore.pgvector.dimensions 对齐。 */
  public static final int VECTOR_STORE_DIMENSIONS = 1024;
}
```

`AsrConfig.java`：

```java
package interview.guide.modules.llmprovider.model;

public record AsrConfig(
    String url,
    String model,
    String language,
    String format,
    Integer sampleRate,
    Boolean enableTurnDetection,
    String turnDetectionType,
    Float turnDetectionThreshold,
    Integer turnDetectionSilenceDurationMs
) implements KindConfig {
}
```

`TtsConfig.java`：

```java
package interview.guide.modules.llmprovider.model;

public record TtsConfig(
    String model,
    String voice,
    String format,
    Integer sampleRate,
    String mode,
    String languageType,
    Float speechRate,
    Integer volume
) implements KindConfig {
}
```

字段全部用包装类型：JSON 缺字段时得到 `null` 而不是 `0`，才能区分"没填"与"填了 0"，并在 Step 5 里给出明确报错。

`turnDetectionThreshold` 与 `speechRate` 用 `Float` 而非 spec §3.2 里的 `Double`：这两处直接喂给 DashScope SDK 的 builder（`QwenAsrService.java:287`、`QwenTtsService.java:185` 附近的 `.turnDetectionThreshold(Float)` / `.speechRate(Float)`），用 `Double` 会在调用点强转。Task 16 Step 5 把这条偏差补回 spec。

- [ ] **Step 5: 写 KindConfigCodec**

```java
package interview.guide.modules.llmprovider.model;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
public class KindConfigCodec {

  /** Jackson 3 默认忽略未知属性，读侧天然宽松，升级加字段无需迁移历史行。 */
  private final ObjectMapper objectMapper;

  public KindConfigCodec(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  public Class<? extends KindConfig> typeOf(ProviderKind kind) {
    return switch (kind) {
      case CHAT -> ChatConfig.class;
      case EMBEDDING -> EmbeddingConfig.class;
      case ASR -> AsrConfig.class;
      case TTS -> TtsConfig.class;
    };
  }

  public KindConfig parse(ProviderKind kind, String json) {
    if (json == null || json.isBlank()) {
      throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID,
          kind.label() + "配置为空，无法解析模型参数");
    }
    KindConfig config;
    try {
      config = objectMapper.readValue(json, typeOf(kind));
    } catch (JacksonException e) {
      throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID,
          kind.label() + "配置无法解析为 " + typeOf(kind).getSimpleName() + ": " + e.getMessage(), e);
    }
    validate(kind, config);
    return config;
  }

  public String write(KindConfig config) {
    try {
      return objectMapper.writeValueAsString(config);
    } catch (JacksonException e) {
      throw new BusinessException(ErrorCode.PROVIDER_CONFIG_WRITE_FAILED,
          "模型参数序列化失败: " + config.getClass().getSimpleName(), e);
    }
  }

  private void validate(ProviderKind kind, KindConfig config) {
    List<String> missing = new ArrayList<>();
    requireText(missing, "model", config.model());

    switch (config) {
      case ChatConfig ignored -> {
      }
      case EmbeddingConfig embedding -> {
        if (embedding.dimensions() == null) {
          missing.add("dimensions");
        } else if (embedding.dimensions() != EmbeddingConfig.VECTOR_STORE_DIMENSIONS) {
          throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID,
              "向量维度只能填 " + EmbeddingConfig.VECTOR_STORE_DIMENSIONS
                  + "，与 vector_store 列一致；改动需要和 Flyway 迁移一起评估");
        }
      }
      case AsrConfig asr -> {
        requireText(missing, "url", asr.url());
        requirePositive(missing, "sampleRate", asr.sampleRate());
        if (asr.enableTurnDetection() == null) {
          missing.add("enableTurnDetection");
        }
        requirePositive(missing, "turnDetectionSilenceDurationMs", asr.turnDetectionSilenceDurationMs());
      }
      case TtsConfig tts -> {
        requireText(missing, "voice", tts.voice());
        requireText(missing, "format", tts.format());
        requirePositive(missing, "sampleRate", tts.sampleRate());
        requirePositive(missing, "volume", tts.volume());
      }
    }

    if (!missing.isEmpty()) {
      throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID,
          kind.label() + "配置缺少必填字段: " + String.join(", ", missing));
    }
  }

  private void requireText(List<String> missing, String field, String value) {
    if (value == null || value.isBlank()) {
      missing.add(field);
    }
  }

  private void requirePositive(List<String> missing, String field, Integer value) {
    if (value == null || value <= 0) {
      missing.add(field);
    }
  }
}
```

`rejectsKindMismatch` 之所以报"缺字段"而不是"类型不符"，是因为 Jackson 忽略未知字段后 `AsrConfig` 读 `CHAT` 得到的是全 null 对象——`validate` 必然先失败，报错信息同样精确，无需额外类型嗅探。

- [ ] **Step 6: 运行测试确认通过**

Run: `./gradlew :app:test --tests "interview.guide.modules.llmprovider.model.KindConfigCodecTest" --no-daemon`
Expected: PASS（10 个测试）。若 `rejectsKindMismatch` 断言的 `"对话"` 未出现，检查 `validate` 是否在消息里带上 `kind.label()`。

- [ ] **Step 7: 提交**

```bash
git add app/src/main/java/interview/guide/modules/llmprovider/model/ \
        app/src/main/java/interview/guide/common/exception/ErrorCode.java \
        app/src/test/java/interview/guide/modules/llmprovider/model/KindConfigCodecTest.java
git commit -m "feat(llm): 增加四类模型配置及 JSON 编解码"
```

### Task 3: ModelProviderCatalog 厂商模板

**Files:**
- Create: `.../model/ModelProviderCatalog.java`
- Test: `app/src/test/java/interview/guide/modules/llmprovider/model/ModelProviderCatalogTest.java`

**Interfaces:**
- Consumes: `ProviderCode`、`ProviderKind`
- Produces: `record ModelProviderCatalog.VendorTemplate(ProviderCode code, String label, String defaultBaseUrl, boolean requiresApiKey, Set<ProviderKind> supportedKinds, Map<ProviderKind, String> defaultModels)`；静态方法 `all(): List<VendorTemplate>`、`of(ProviderCode): VendorTemplate`、`requiresApiKey(ProviderCode): boolean`。

- [ ] **Step 1: 写失败的测试**

```java
package interview.guide.modules.llmprovider.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("厂商模板目录")
class ModelProviderCatalogTest {

  @Test
  @DisplayName("每个厂商都有模板，否则前端选了厂商拿不到默认地址")
  void coversEveryProviderCode() {
    Set<ProviderCode> templated = ModelProviderCatalog.all().stream()
        .map(ModelProviderCatalog.VendorTemplate::code)
        .collect(Collectors.toSet());
    assertThat(templated).containsExactlyInAnyOrderElementsOf(
        Arrays.asList(ProviderCode.values()));
  }

  @Test
  @DisplayName("dashscope 覆盖四种类型并给出默认模型")
  void dashscopeSupportsAllKinds() {
    ModelProviderCatalog.VendorTemplate template = ModelProviderCatalog.of(ProviderCode.DASHSCOPE);
    assertThat(template.supportedKinds()).containsExactlyInAnyOrder(
        ProviderKind.CHAT, ProviderKind.EMBEDDING, ProviderKind.ASR, ProviderKind.TTS);
    assertThat(template.requiresApiKey()).isTrue();
    assertThat(template.defaultModels().get(ProviderKind.CHAT)).isEqualTo("qwen3.5-flash");
    assertThat(template.defaultModels().get(ProviderKind.EMBEDDING)).isEqualTo("text-embedding-v3");
  }

  @Test
  @DisplayName("本地推理不需要 API Key")
  void localRuntimesSkipApiKey() {
    assertThat(ModelProviderCatalog.requiresApiKey(ProviderCode.LMSTUDIO)).isFalse();
    assertThat(ModelProviderCatalog.requiresApiKey(ProviderCode.OLLAMA)).isFalse();
    assertThat(ModelProviderCatalog.requiresApiKey(ProviderCode.DASHSCOPE)).isTrue();
  }

  @Test
  @DisplayName("自定义接入点没有默认地址，必须用户填写")
  void customHasNoDefaultBaseUrl() {
    assertThat(ModelProviderCatalog.of(ProviderCode.CUSTOM).defaultBaseUrl()).isEmpty();
  }

  @Test
  @DisplayName("模板给出的默认地址均带版本路径或留空")
  void baseUrlsLookComplete() {
    for (ModelProviderCatalog.VendorTemplate template : ModelProviderCatalog.all()) {
      String url = template.defaultBaseUrl();
      if (!url.isEmpty()) {
        assertThat(url).matches("https?://.+");
      }
    }
  }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `./gradlew :app:test --tests "interview.guide.modules.llmprovider.model.ModelProviderCatalogTest" --no-daemon`
Expected: 编译失败 `cannot find symbol ModelProviderCatalog`。

- [ ] **Step 3: 写目录**

默认值取自被删除的 yaml 配置（`application-pre.yml:51-57`、`application.yml:113-132`），保持迁移前后用户填的默认值不变。

```java
package interview.guide.modules.llmprovider.model;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 厂商静态目录。原先由 application-<profile>.yml 承担，播种取消后移到代码里，
 * 使"某厂商是否需要 API Key""默认地址"只有一处定义。
 */
public final class ModelProviderCatalog {

  public record VendorTemplate(
      ProviderCode code,
      String label,
      String defaultBaseUrl,
      boolean requiresApiKey,
      Set<ProviderKind> supportedKinds,
      Map<ProviderKind, String> defaultModels
  ) {
  }

  private static final List<VendorTemplate> TEMPLATES = List.of(
      new VendorTemplate(ProviderCode.DASHSCOPE, "阿里云百炼",
          "https://dashscope.aliyuncs.com/compatible-mode/v1", true,
          EnumSet.allOf(ProviderKind.class),
          Map.of(ProviderKind.CHAT, "qwen3.5-flash",
              ProviderKind.EMBEDDING, "text-embedding-v3",
              ProviderKind.ASR, "qwen3-asr-flash-realtime",
              ProviderKind.TTS, "qwen3-tts-flash-realtime")),
      new VendorTemplate(ProviderCode.OPENAI, "OpenAI",
          "https://api.openai.com/v1", true,
          EnumSet.of(ProviderKind.CHAT, ProviderKind.EMBEDDING),
          Map.of(ProviderKind.CHAT, "gpt-4o-mini", ProviderKind.EMBEDDING, "text-embedding-3-small")),
      new VendorTemplate(ProviderCode.DEEPSEEK, "DeepSeek",
          "https://api.deepseek.com", true,
          Set.of(ProviderKind.CHAT), Map.of(ProviderKind.CHAT, "deepseek-v4-flash")),
      new VendorTemplate(ProviderCode.KIMI, "Kimi",
          "https://api.moonshot.cn/v1", true,
          Set.of(ProviderKind.CHAT), Map.of(ProviderKind.CHAT, "kimi-latest")),
      new VendorTemplate(ProviderCode.GLM, "智谱 GLM",
          "https://open.bigmodel.cn/api/coding/paas/v4", true,
          EnumSet.of(ProviderKind.CHAT, ProviderKind.EMBEDDING),
          Map.of(ProviderKind.CHAT, "glm-5", ProviderKind.EMBEDDING, "embedding-3")),
      new VendorTemplate(ProviderCode.OLLAMA, "Ollama（本地）",
          "http://localhost:11434/v1", false,
          EnumSet.of(ProviderKind.CHAT, ProviderKind.EMBEDDING),
          Map.of(ProviderKind.CHAT, "qwen2.5:7b", ProviderKind.EMBEDDING, "nomic-embed-text")),
      new VendorTemplate(ProviderCode.LMSTUDIO, "LM Studio（本地）",
          "http://localhost:1234/v1", false,
          EnumSet.of(ProviderKind.CHAT, ProviderKind.EMBEDDING),
          Map.of(ProviderKind.CHAT, "qwen2.5-7b-instruct")),
      new VendorTemplate(ProviderCode.CUSTOM, "自定义（OpenAI 兼容）",
          "", true, EnumSet.allOf(ProviderKind.class), Map.of())
  );

  private static final Map<ProviderCode, VendorTemplate> BY_CODE = TEMPLATES.stream()
      .collect(java.util.stream.Collectors.toUnmodifiableMap(VendorTemplate::code, t -> t));

  private ModelProviderCatalog() {
  }

  public static List<VendorTemplate> all() {
    return TEMPLATES;
  }

  public static VendorTemplate of(ProviderCode code) {
    VendorTemplate template = BY_CODE.get(code);
    if (template == null) {
      throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID, "厂商 " + code + " 缺少模板定义");
    }
    return template;
  }

  public static boolean requiresApiKey(ProviderCode code) {
    return of(code).requiresApiKey();
  }

  public static boolean supports(ProviderCode code, ProviderKind kind) {
    return of(code).supportedKinds().contains(kind);
  }
}
```

注：`lmstudio` 的 `defaultModels` 故意不含 `EMBEDDING` 键——`Map.of` 不接收 null，缺键即"该厂商无推荐向量模型"，前端留空由用户填。

- [ ] **Step 4: 运行测试确认通过**

Run: `./gradlew :app:test --tests "interview.guide.modules.llmprovider.model.ModelProviderCatalogTest" --no-daemon`
Expected: PASS（5 个测试）

- [ ] **Step 5: 提交**

```bash
git add app/src/main/java/interview/guide/modules/llmprovider/model/ModelProviderCatalog.java \
        app/src/test/java/interview/guide/modules/llmprovider/model/ModelProviderCatalogTest.java
git commit -m "feat(llm): 增加厂商模板目录，取代 application 中的 provider 预设"
```

### Task 4: Flyway 迁移脚本

**Files:**
- Create: `app/src/main/resources/db/migration/V20261209__rebuild_llm_provider_config.sql`
- Modify: `app/src/main/resources/db/migration/README.md`（追加一节，说明本次为破坏性重建）

**Interfaces:**
- Consumes: 无
- Produces: PostgreSQL 中的目标 schema —— `llm_provider_config`（BIGINT 主键 + `kind`/`provider`/`name`/`config`）与 `llm_active_binding`（四行，`binding_id` 全为 NULL）。

- [ ] **Step 1: 确认当前库无需要保留的数据（阻塞步骤）**

本迁移 `DROP TABLE`，无回滚。用户已确认无历史数据，但执行前仍须核对：

```bash
psql "postgresql://simple_rxb@192.168.31.177:5432/interview_guide" \
  -c "select count(*) as providers from llm_provider_config;"
```

Expected: 输出 `0`，或用户明确同意丢弃。非 0 时停下来报告，不要继续。若当前环境连不上数据库，把本步骤留到 Task 16 的人工清单里执行。

- [ ] **Step 2: 写迁移脚本**

```sql
-- 重建模型接入点表：按 kind 分型，类型专属参数进 config JSON。
-- 同时用 llm_active_binding 取代 llm_global_setting：每个 kind 恒定一行指针，
-- 生效与否只由指针决定（不再有 enabled 开关，避免两套真相）。
-- 本次为破坏性重建，不迁移旧数据。

DROP TABLE IF EXISTS llm_provider_config;
CREATE TABLE llm_provider_config (
  id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  kind               SMALLINT     NOT NULL,
  provider           SMALLINT     NOT NULL,
  name               VARCHAR(128) NOT NULL,
  base_url           VARCHAR(512) NOT NULL,
  api_key_ciphertext VARCHAR(4096),
  api_key_nonce      VARCHAR(64),
  config             TEXT         NOT NULL DEFAULT '{}',
  created_at         TIMESTAMP(6) NOT NULL,
  updated_at         TIMESTAMP(6) NOT NULL,
  CONSTRAINT uk_llm_provider_kind_name UNIQUE (kind, name),
  -- 密文与 nonce 必须成对：半对必然解不开
  CONSTRAINT ck_llm_key_pair CHECK ((api_key_ciphertext IS NULL) = (api_key_nonce IS NULL))
);
CREATE INDEX idx_llm_provider_kind ON llm_provider_config (kind);

DROP TABLE IF EXISTS llm_global_setting;
CREATE TABLE llm_active_binding (
  kind       SMALLINT PRIMARY KEY,
  binding_id BIGINT,
  updated_at TIMESTAMP(6) NOT NULL
);
-- 四个 kind 各一行，binding_id 为空表示未配置；主键即唯一性，不用部分唯一索引以便 H2 也能表达
INSERT INTO llm_active_binding (kind, binding_id, updated_at)
VALUES (1, NULL, now()), (2, NULL, now()), (3, NULL, now()), (4, NULL, now());
```

- [ ] **Step 3: 校验脚本能跑（一次性 PostgreSQL）**

Flyway 脚本不在单测里执行，只能临时验：

```bash
docker run -d --name ig-migration-check -e POSTGRES_PASSWORD=pg -p 55432:5432 \
  pgvector/pgvector:pg16
until docker exec ig-migration-check pg_isready -U postgres >/dev/null 2>&1; do sleep 1; done
for f in app/src/main/resources/db/migration/V*.sql; do
  docker exec -i ig-migration-check psql -U postgres -q -c 'CREATE EXTENSION IF NOT EXISTS vector;' \
    && break
done
docker exec ig-migration-check createdb -U postgres interview_guide
for f in $(ls app/src/main/resources/db/migration/V*.sql | sort -V); do
  docker exec -i ig-migration-check psql -U postgres -d interview_guide -v ON_ERROR_STOP=1 -f - < "$f"
done
docker exec ig-migration-check psql -U postgres -d interview_guide -c '\d llm_provider_config' -c 'select * from llm_active_binding;'
docker rm -f ig-migration-check
```

Expected: 每条 `psql -f` 无报错；`\d` 显示 `id bigint`、`kind smallint`、`config text not null`、`uk_llm_provider_kind_name`；查询返回 4 行且 `binding_id` 全为 NULL。

若本机无法起 Docker，把命令与期望输出记进 Task 16 清单，跳过本步骤但不得跳过后续验收。

- [ ] **Step 4: 在迁移目录 README 追加说明**

`app/src/main/resources/db/migration/README.md` 末尾加：

```markdown
## V20261209__rebuild_llm_provider_config.sql

破坏性重建 `llm_provider_config` 并删除 `llm_global_setting`，不迁移旧数据。
升级该版本前必须确认旧库中的 provider 配置可以丢弃，或手工按新表结构重建。
模型类型编码：1 CHAT / 2 EMBEDDING / 3 ASR / 4 TTS，见 `ProviderKind.java`。
```

- [ ] **Step 5: 提交**

```bash
git add app/src/main/resources/db/migration/V20261209__rebuild_llm_provider_config.sql \
        app/src/main/resources/db/migration/README.md
git commit -m "feat(db): 按 kind 重建模型接入点表并引入激活指针"
```

---

## 阶段二：存储与解析切换

### Task 5: 实体重建、激活指针与 Registry 按 kind 解析

一个任务，因为实体列、指针表与解析逻辑互为编译依赖：拆开会留下无法编译的中间态。旧签名的 `String` 参数方法保留为 `@Deprecated` 委托，使 12 处业务调用点在本任务后仍编译通过，实际迁移放到 Task 7。

**Files:**
- Modify: `.../model/LlmProviderEntity.java`（整体重写）
- Create: `.../model/LlmActiveBindingEntity.java`
- Create: `.../repository/LlmActiveBindingRepository.java`
- Modify: `.../repository/LlmProviderRepository.java`
- Delete: `.../model/LlmGlobalSettingEntity.java`
- Delete: `.../repository/LlmGlobalSettingRepository.java`
- Modify: `app/src/main/java/interview/guide/common/ai/LlmProviderRegistry.java`
- Modify: `.../service/ApiKeyEncryptionService.java:82-95`（decrypt 支持 null 密文）
- Test: `app/src/test/java/interview/guide/common/ai/LlmProviderRegistryResolveTest.java`
- Test: `app/src/test/java/interview/guide/modules/llmprovider/service/LlmProviderRegistryTest.java`（移动并重写，原 `app/src/test/java/interview/guide/common/ai/LlmProviderRegistryTest.java` 删除）

**Interfaces:**
- Consumes: `ProviderKind` / `ProviderCode` / 两个 converter（Task 1）、`KindConfig` / `KindConfigCodec`（Task 2）、`ModelProviderCatalog.requiresApiKey`（Task 3）、`ErrorCode.AI_NOT_CONFIGURED`（Task 2）
- Produces:
  - `LlmProviderEntity`：`Long getId()`、`ProviderKind getKind()`、`ProviderCode getProvider()`、`String getName()`、`String getBaseUrl()`、`String getApiKeyCiphertext()`、`String getApiKeyNonce()`、`String getConfig()`（JSON 串）、`LocalDateTime getUpdatedAt()`
  - `LlmActiveBindingEntity`：`ProviderKind getKind()`、`Long getBindingId()`、`void setBindingId(Long)`
  - `LlmActiveBindingRepository.findByKind(ProviderKind): Optional<LlmActiveBindingEntity>`、`clearByBindingId(Long, LocalDateTime): int`
  - `LlmProviderRepository.findByKindOrderByCreatedAtAsc(ProviderKind): List<LlmProviderEntity>`、`existsByKindAndName(ProviderKind, String): boolean`、`findAllByOrderByKindAscUpdatedAtDesc(): List<LlmProviderEntity>`
  - `LlmProviderRegistry.requireActive(ProviderKind): ResolvedConfig`（抛 7006）、`findActive(ProviderKind): Optional<ResolvedConfig>`、`record ResolvedConfig(Long id, ProviderCode provider, String name, String baseUrl, String apiKey, KindConfig config, LocalDateTime updatedAt)`
  - `LlmProviderRegistry.getChatClient()` / `getPlainChatClient()` / `getVoiceChatClient()` / `getEmbeddingModel()`（均无参）

- [ ] **Step 1: 写失败的测试**

```java
package interview.guide.common.ai;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.llmprovider.model.AsrConfig;
import interview.guide.modules.llmprovider.model.ChatConfig;
import interview.guide.modules.llmprovider.model.KindConfigCodec;
import interview.guide.modules.llmprovider.model.LlmActiveBindingEntity;
import interview.guide.modules.llmprovider.model.LlmProviderEntity;
import interview.guide.modules.llmprovider.model.ProviderCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import interview.guide.modules.llmprovider.repository.LlmActiveBindingRepository;
import interview.guide.modules.llmprovider.repository.LlmProviderRepository;
import interview.guide.modules.llmprovider.service.ApiKeyEncryptionService;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("按激活指针解析模型配置")
class LlmProviderRegistryResolveTest {

  @Mock
  private LlmProviderRepository providerRepository;

  @Mock
  private LlmActiveBindingRepository bindingRepository;

  @Mock
  private ApiKeyEncryptionService encryptionService;

  private LlmProviderRegistry registry;

  @BeforeEach
  void setUp() {
    registry = new TestRegistryFactory().create(providerRepository, bindingRepository,
        encryptionService, new KindConfigCodec(new ObjectMapper()));
  }

  private LlmActiveBindingEntity binding(ProviderKind kind, Long id) {
    LlmActiveBindingEntity entity = new LlmActiveBindingEntity();
    entity.setKind(kind);
    entity.setBindingId(id);
    return entity;
  }

  private LlmProviderEntity row(Long id, ProviderKind kind, String apiKeyCiphertext) {
    LlmProviderEntity entity = new LlmProviderEntity();
    entity.setId(id);
    entity.setKind(kind);
    entity.setProvider(ProviderCode.DASHSCOPE);
    entity.setName(kind.label() + "接入点");
    entity.setBaseUrl("https://dashscope.aliyuncs.com/compatible-mode/v1");
    entity.setApiKeyCiphertext(apiKeyCiphertext);
    entity.setApiKeyNonce(apiKeyCiphertext == null ? null : "nonce");
    entity.setConfig("""
        {"model":"qwen4-max","temperature":0.2}""");
    entity.setUpdatedAt(LocalDateTime.of(2026, 12, 9, 10, 0));
    return entity;
  }

  @Nested
  @DisplayName("未配置时的判定")
  class NotConfigured {

    @Test
    @DisplayName("指针行不存在")
    void missingPointerRow() {
      when(bindingRepository.findByKind(ProviderKind.CHAT)).thenReturn(Optional.empty());
      assertThatThrownBy(() -> registry.requireActive(ProviderKind.CHAT))
          .isInstanceOf(BusinessException.class)
          .extracting(e -> ((BusinessException) e).getCode())
          .isEqualTo(ErrorCode.AI_NOT_CONFIGURED.getCode());
    }

    @Test
    @DisplayName("指针行存在但 binding_id 为空")
    void pointerRowWithNullBinding() {
      when(bindingRepository.findByKind(ProviderKind.CHAT))
          .thenReturn(Optional.of(binding(ProviderKind.CHAT, null)));
      assertThat(registry.findActive(ProviderKind.CHAT)).isEmpty();
    }

    @Test
    @DisplayName("指针悬垂：目标行已删除")
    void danglingPointer() {
      when(bindingRepository.findByKind(ProviderKind.CHAT))
          .thenReturn(Optional.of(binding(ProviderKind.CHAT, 7L)));
      when(providerRepository.findById(7L)).thenReturn(Optional.empty());
      assertThat(registry.findActive(ProviderKind.CHAT)).isEmpty();
    }

    @Test
    @DisplayName("目标行的 kind 与指针不一致")
    void kindMismatch() {
      when(bindingRepository.findByKind(ProviderKind.CHAT))
          .thenReturn(Optional.of(binding(ProviderKind.CHAT, 7L)));
      when(providerRepository.findById(7L))
          .thenReturn(Optional.of(row(7L, ProviderKind.EMBEDDING, "cipher")));
      assertThat(registry.findActive(ProviderKind.CHAT)).isEmpty();
    }

    @Test
    @DisplayName("需要 key 的厂商密文为空")
    void requiredKeyMissing() {
      when(bindingRepository.findByKind(ProviderKind.CHAT))
          .thenReturn(Optional.of(binding(ProviderKind.CHAT, 7L)));
      when(providerRepository.findById(7L))
          .thenReturn(Optional.of(row(7L, ProviderKind.CHAT, null)));
      when(encryptionService.decrypt(null, null)).thenReturn(null);
      assertThat(registry.findActive(ProviderKind.CHAT)).isEmpty();
    }

    @Test
    @DisplayName("错误信息带上是哪个服务没配")
    void messageNamesTheKind() {
      when(bindingRepository.findByKind(ProviderKind.ASR)).thenReturn(Optional.empty());
      assertThatThrownBy(() -> registry.requireActive(ProviderKind.ASR))
          .hasMessageContaining("语音识别")
          .hasMessageContaining("设置页");
    }
  }

  @Test
  @DisplayName("配置完整时解析出厂商、地址、明文 key 与类型参数")
  void resolvesFullConfig() {
    when(bindingRepository.findByKind(ProviderKind.CHAT))
        .thenReturn(Optional.of(binding(ProviderKind.CHAT, 7L)));
    when(providerRepository.findById(7L))
        .thenReturn(Optional.of(row(7L, ProviderKind.CHAT, "cipher")));
    when(encryptionService.decrypt("nonce", "cipher")).thenReturn("sk-real");

    LlmProviderRegistry.ResolvedConfig resolved = registry.requireActive(ProviderKind.CHAT);

    assertThat(resolved.id()).isEqualTo(7L);
    assertThat(resolved.provider()).isEqualTo(ProviderCode.DASHSCOPE);
    assertThat(resolved.apiKey()).isEqualTo("sk-real");
    assertThat(resolved.config()).isEqualTo(new ChatConfig("qwen4-max", 0.2));
  }

  @Test
  @DisplayName("本地推理厂商允许无 key")
  void localProviderNeedsNoKey() {
    LlmProviderEntity row = row(8L, ProviderKind.CHAT, null);
    row.setProvider(ProviderCode.LMSTUDIO);
    when(bindingRepository.findByKind(ProviderKind.CHAT))
        .thenReturn(Optional.of(binding(ProviderKind.CHAT, 8L)));
    when(providerRepository.findById(8L)).thenReturn(Optional.of(row));

    assertThat(registry.requireActive(ProviderKind.CHAT).apiKey()).isNull();
  }
}
```

`TestRegistryFactory` 不是新文件——`LlmProviderRegistry` 保留一个仅用于测试的构造器（Step 5 里定义），把该辅助类内联成测试文件的 package-private 静态方法。若嫌多余，可直接在测试里 `new LlmProviderRegistry(null, providerRepository, bindingRepository, encryptionService, codec, null, null, null)`。按后者写：删掉 `TestRegistryFactory` 两行，改为直接构造，`properties` 传 null（`properties` 只用于 advisors 配置，null 时按禁用处理，见 Step 5）。

- [ ] **Step 2: 运行测试确认失败**

Run: `./gradlew :app:test --tests "interview.guide.common.ai.LlmProviderRegistryResolveTest" --no-daemon`
Expected: 编译失败，`cannot find symbol LlmActiveBindingEntity` / `requireActive`。

- [ ] **Step 3: 重写实体**

`LlmProviderEntity.java` 全文替换：

```java
package interview.guide.modules.llmprovider.model;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "llm_provider_config",
    uniqueConstraints = @UniqueConstraint(name = "uk_llm_provider_kind_name",
        columnNames = {"kind", "name"}))
public class LlmProviderEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Convert(converter = ProviderKindConverter.class)
  @Column(name = "kind", nullable = false)
  private ProviderKind kind;

  @Convert(converter = ProviderCodeConverter.class)
  @Column(name = "provider", nullable = false)
  private ProviderCode provider;

  @Column(nullable = false, length = 128)
  private String name;

  @Column(name = "base_url", nullable = false, length = 512)
  private String baseUrl;

  /** 本地推理厂商可以没有 key，成对约束见 V20261209 的 ck_llm_key_pair。 */
  @Column(name = "api_key_ciphertext", length = 4096)
  private String apiKeyCiphertext;

  @Column(name = "api_key_nonce", length = 64)
  private String apiKeyNonce;

  /** KindConfig 的 JSON 序列化结果，字段随 kind 变化。 */
  @Column(nullable = false, columnDefinition = "text")
  private String config;

  @Column(name = "created_at", nullable = false)
  private LocalDateTime createdAt;

  @Column(name = "updated_at", nullable = false)
  private LocalDateTime updatedAt;

  @PrePersist
  void prePersist() {
    LocalDateTime now = LocalDateTime.now();
    if (createdAt == null) {
      createdAt = now;
    }
    updatedAt = now;
  }

  @PreUpdate
  void preUpdate() {
    updatedAt = LocalDateTime.now();
  }
}
```

- [ ] **Step 4: 新增指针实体与两个 Repository，删除旧的 global setting**

`LlmActiveBindingEntity.java`：

```java
package interview.guide.modules.llmprovider.model;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@Entity
@Table(name = "llm_active_binding")
public class LlmActiveBindingEntity {

  @Id
  @Convert(converter = ProviderKindConverter.class)
  @Column(name = "kind", nullable = false)
  private ProviderKind kind;

  /** 指向 llm_provider_config.id，无外键；为 null 表示该类型未启用。 */
  @Column(name = "binding_id")
  private Long bindingId;

  @Column(name = "updated_at", nullable = false)
  private LocalDateTime updatedAt;

  @PrePersist
  @PreUpdate
  void touch() {
    updatedAt = LocalDateTime.now();
  }
}
```

`LlmActiveBindingRepository.java`：

```java
package interview.guide.modules.llmprovider.repository;

import interview.guide.modules.llmprovider.model.LlmActiveBindingEntity;
import interview.guide.modules.llmprovider.model.ProviderKind;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LlmActiveBindingRepository extends JpaRepository<LlmActiveBindingEntity, ProviderKind> {

  /**
   * 主键上挂了 AttributeConverter，Hibernate 在 findById 的 id 转换上行为不够直观，
   * 统一用 JPQL 显式比较，避免"查不到指针行"被误判为未配置。
   */
  @Query("select b from LlmActiveBindingEntity b where b.kind = :kind")
  Optional<LlmActiveBindingEntity> findByKind(@Param("kind") ProviderKind kind);

  @Modifying
  @Query("""
      update LlmActiveBindingEntity b
         set b.bindingId = null, b.updatedAt = :now
       where b.bindingId = :bindingId""")
  int clearByBindingId(@Param("bindingId") Long bindingId, @Param("now") LocalDateTime now);
}
```

`LlmProviderRepository.java` 全文替换：

```java
package interview.guide.modules.llmprovider.repository;

import interview.guide.modules.llmprovider.model.LlmProviderEntity;
import interview.guide.modules.llmprovider.model.ProviderKind;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LlmProviderRepository extends JpaRepository<LlmProviderEntity, Long> {

  List<LlmProviderEntity> findByKindOrderByCreatedAtAsc(ProviderKind kind);

  boolean existsByKindAndName(ProviderKind kind, String name);

  List<LlmProviderEntity> findAllByOrderByKindAscNameAsc();
}
```

```bash
git rm app/src/main/java/interview/guide/modules/llmprovider/model/LlmGlobalSettingEntity.java \
       app/src/main/java/interview/guide/modules/llmprovider/repository/LlmGlobalSettingRepository.java
```

- [ ] **Step 5: 重写 Registry**

保留 `clientCache` / `chatModelCache` / `embeddingModelCache` 三个 `ConcurrentHashMap` 与 `reload()`，改动集中在解析入口。

字段与构造器（替换 :49-85）：

```java
    private final LlmProviderProperties properties;
    private final Map<String, ChatClient> clientCache = new ConcurrentHashMap<>();
    private final Map<String, OpenAiChatModel> chatModelCache = new ConcurrentHashMap<>();
    private final Map<String, EmbeddingModel> embeddingModelCache = new ConcurrentHashMap<>();
    private final LlmProviderRepository providerRepository;
    private final LlmActiveBindingRepository bindingRepository;
    private final ApiKeyEncryptionService encryptionService;
    private final KindConfigCodec configCodec;

    private final ToolCallingManager toolCallingManager;
    private final ObservationRegistry observationRegistry;
    private final ToolCallback interviewSkillsToolCallback;

    @Autowired
    public LlmProviderRegistry(
            LlmProviderProperties properties,
            LlmProviderRepository providerRepository,
            LlmActiveBindingRepository bindingRepository,
            ApiKeyEncryptionService encryptionService,
            KindConfigCodec configCodec,
            @Autowired(required = false) ToolCallingManager toolCallingManager,
            @Autowired(required = false) ObservationRegistry observationRegistry,
            @Autowired(required = false) @Qualifier("interviewSkillsToolCallback") ToolCallback interviewSkillsToolCallback) {
        this.properties = properties;
        this.providerRepository = providerRepository;
        this.bindingRepository = bindingRepository;
        this.encryptionService = encryptionService;
        this.configCodec = configCodec;
        this.toolCallingManager = toolCallingManager;
        this.observationRegistry = observationRegistry;
        this.interviewSkillsToolCallback = interviewSkillsToolCallback;
    }

    /** 无持久层的轻量构造器，供连通性/路径类测试直接验证客户端构建。 */
    public LlmProviderRegistry(KindConfigCodec configCodec,
                               ToolCallingManager toolCallingManager,
                               ObservationRegistry observationRegistry,
                               ToolCallback interviewSkillsToolCallback) {
        this(null, null, null, null, configCodec, toolCallingManager, observationRegistry,
            interviewSkillsToolCallback);
    }
```

解析方法（新增，放在 `reload()` 之后）：

```java
    /** 解析某类型当前生效的配置；未配置抛 AI_NOT_CONFIGURED，由入口守卫与调用点共用。 */
    public ResolvedConfig requireActive(ProviderKind kind) {
        return findActive(kind).orElseThrow(() -> new BusinessException(ErrorCode.AI_NOT_CONFIGURED,
            "尚未配置" + kind.label() + "服务，请先在设置页完成配置"));
    }

    public Optional<ResolvedConfig> findActive(ProviderKind kind) {
        if (providerRepository == null || bindingRepository == null || encryptionService == null) {
            return Optional.empty();
        }
        Long bindingId = bindingRepository.findByKind(kind)
            .map(LlmActiveBindingEntity::getBindingId)
            .orElse(null);
        if (bindingId == null) {
            return Optional.empty();
        }
        return providerRepository.findById(bindingId)
            .filter(row -> row.getKind() == kind)
            .filter(row -> !isBlank(row.getBaseUrl()))
            .filter(row -> hasUsableCredential(row))
            .map(this::toResolved);
    }

    private boolean hasUsableCredential(LlmProviderEntity row) {
        if (row.getApiKeyCiphertext() != null) {
            return true;
        }
        return !ModelProviderCatalog.requiresApiKey(row.getProvider());
    }

    private ResolvedConfig toResolved(LlmProviderEntity row) {
        return new ResolvedConfig(
            row.getId(),
            row.getProvider(),
            row.getName(),
            row.getBaseUrl(),
            encryptionService.decrypt(row.getApiKeyNonce(), row.getApiKeyCiphertext()),
            configCodec.parse(row.getKind(), row.getConfig()),
            row.getUpdatedAt()
        );
    }

    public record ResolvedConfig(
        Long id,
        ProviderCode provider,
        String name,
        String baseUrl,
        String apiKey,
        KindConfig config,
        LocalDateTime updatedAt
    ) {
    }
```

公开取客户端方法（替换 :95-170 全体）：

```java
    /** 生效对话配置的 ChatClient（带 SkillsTool 与默认 Advisor）。 */
    public ChatClient getChatClient() {
        ResolvedConfig config = requireActive(ProviderKind.CHAT);
        return clientCache.computeIfAbsent(clientKey(ProviderKind.CHAT, config),
            key -> createChatClient(config));
    }

    /** 不带工具回调的 ChatClient，用于结构化输出与知识库查询。 */
    public ChatClient getPlainChatClient() {
        ResolvedConfig config = requireActive(ProviderKind.CHAT);
        return clientCache.computeIfAbsent(clientKey(ProviderKind.CHAT, config) + ":plain",
            key -> createPlainChatClient(config));
    }

    /** 语音面试专用：SkillsTool + 流式 ToolCallAdvisor，不挂 Memory。 */
    public ChatClient getVoiceChatClient() {
        ResolvedConfig config = requireActive(ProviderKind.CHAT);
        return clientCache.computeIfAbsent(clientKey(ProviderKind.CHAT, config) + ":voice",
            key -> createVoiceChatClient(config));
    }

    public EmbeddingModel getEmbeddingModel() {
        ResolvedConfig config = requireActive(ProviderKind.EMBEDDING);
        return embeddingModelCache.computeIfAbsent(clientKey(ProviderKind.EMBEDDING, config),
            key -> createEmbeddingModel(config));
    }

    /**
     * 缓存键含 updatedAt：改配置或删后重建同 id 的行都会换键，
     * 否则旧 baseUrl / key 会一直留在客户端里。
     */
    private String clientKey(ProviderKind kind, ResolvedConfig config) {
        return kind.name() + ":" + config.id() + "@" + config.updatedAt();
    }
```

构建方法改为吃 `ResolvedConfig`（替换 :172-264）：`createChatClient(ResolvedConfig)`、`createPlainChatClient(ResolvedConfig)`、`createVoiceChatClient(ResolvedConfig)`、`getChatModel(ResolvedConfig)`、`buildChatModel(ResolvedConfig)`、`createEmbeddingModel(ResolvedConfig)`。以 `buildChatModel` 为例，其余同形：

```java
    private OpenAiChatModel buildChatModel(ResolvedConfig config) {
        ChatConfig chat = (ChatConfig) config.config();
        log.info("[LlmProviderRegistry] Building ChatModel - name: {}, BaseUrl: {}, Model: {}",
                 config.name(), config.baseUrl(), chat.model());

        OpenAIClient openAiClient = ApiPathResolver.buildOpenAiClient(config.baseUrl(), config.apiKey());

        OpenAiChatOptions options = OpenAiChatOptions.builder()
                .model(chat.model())
                .temperature(chat.temperature() != null ? chat.temperature() : 0.2)
                .build();

        return OpenAiChatModel.builder()
            .openAiClient(openAiClient)
            .openAiClientAsync(openAiClient.async())
            .options(options)
            .observationRegistry(observationRegistry != null ? observationRegistry : ObservationRegistry.NOOP)
            .build();
    }
```

`createEmbeddingModel(ResolvedConfig)` 里 `EmbeddingConfig embedding = (EmbeddingConfig) config.config();`，`.model(embedding.model()).dimensions(embedding.dimensions())`，删掉 `supportsEmbedding` 判断（该列已不存在，能力由 `kind=EMBEDDING` 是否存在表达）。

删除：`loadProviderOrThrow`、`loadProviderFromPropertiesOrThrow`、`resolveProviderId`、`resolveDefaultChatProviderId`、`resolveDefaultEmbeddingProviderId`、`resolveEmbeddingDimensions`、`ProviderSnapshot` record、`globalSettingRepository` 字段。

四个 `@Deprecated` 委托（放在公开取客户端方法之后，Task 7 删除）：

```java
    /** @deprecated 用无参重载，激活指针决定用哪个接入点。 */
    @Deprecated(forRemoval = true)
    public ChatClient getChatClient(String ignored) {
        return getChatClient();
    }

    @Deprecated(forRemoval = true)
    public ChatClient getDefaultChatClient() {
        return getChatClient();
    }

    @Deprecated(forRemoval = true)
    public ChatClient getChatClientOrDefault(String ignored) {
        return getChatClient();
    }

    @Deprecated(forRemoval = true)
    public ChatClient getPlainChatClient(String ignored) {
        return getPlainChatClient();
    }

    @Deprecated(forRemoval = true)
    public ChatClient getVoiceChatClient(String ignored) {
        return getVoiceChatClient();
    }

    @Deprecated(forRemoval = true)
    public EmbeddingModel getEmbeddingModel(String ignored) {
        return getEmbeddingModel();
    }

    @Deprecated(forRemoval = true)
    public EmbeddingModel getDefaultEmbeddingModel() {
        return getEmbeddingModel();
    }
```

`buildDefaultAdvisors` 与 `buildSafeGuardAdvisor` 保留，但开头加 null 保护，因为轻量构造器允许 `properties == null`：

```java
    private List<Advisor> buildDefaultAdvisors() {
        AdvisorConfig config = properties == null ? null : properties.getAdvisors();
        ...
    }
```

（`buildDefaultAdvisors(String providerId)` 的参数只用于日志，改为无参并去掉那行日志里的 provider。）

- [ ] **Step 6: 让 decrypt 接受空密文**

`ApiKeyEncryptionService.decrypt(...)`（:82-95）当前对 null 密文会走 `Base64.getDecoder().decode(null)` 抛 NPE，而本地推理厂商的密文就是 null。在方法开头加：

```java
  public String decrypt(String nonce, String ciphertext) {
    if (ciphertext == null || ciphertext.isBlank() || nonce == null || nonce.isBlank()) {
      return null;
    }
    ...
  }
```

对应测试补进 `app/src/test/java/interview/guide/modules/llmprovider/service/`（若无该测试类则新建 `ApiKeyEncryptionServiceTest.java`）：

```java
  @Test
  @DisplayName("本地推理没有密文时返回 null 而不是抛异常")
  void decryptToleratesAbsentCiphertext() {
    ApiKeyEncryptionService service = new ApiKeyEncryptionService(properties);
    service.init();
    assertThat(service.decrypt(null, null)).isNull();
    assertThat(service.decrypt("nonce", "")).isNull();
  }
```

（`properties` 为该测试里的 `@Mock`，`getSecurity()` 返回带 `apiKeyEncryptionKey` 的 `SecurityConfig`。）

- [ ] **Step 7: 重写 `LlmProviderRegistryTest`**

原文件 `app/src/test/java/interview/guide/common/ai/LlmProviderRegistryTest.java` 依赖 `properties.getProviders()` 的 yaml 回退路径，该路径已删除，整文件作废：

```bash
git rm app/src/test/java/interview/guide/common/ai/LlmProviderRegistryTest.java
```

把 `Step 1` 的 `LlmProviderRegistryResolveTest.java` 留在 `common/ai/`（与被测类同包，便于 `TestRegistryFactory` 式构造），并把原文件里**仍然有效**的客户端构建断言（`ChatClient` 非空、同 id 二次取命中缓存、`reload()` 后重建）搬进新文件的 `@Nested class ClientCache`：

```java
  @Nested
  @DisplayName("客户端缓存")
  class ClientCache {

    @Test
    @DisplayName("同一配置重复取用命中缓存，不重建 ChatClient")
    void reusesCachedClient() {
      stubActiveChat();
      ChatClient first = registry.getPlainChatClient();
      ChatClient second = registry.getPlainChatClient();
      assertThat(first).isSameAs(second);
    }

    @Test
    @DisplayName("配置更新时间变化后重建客户端")
    void rebuildsAfterUpdate() {
      stubActiveChat();
      ChatClient before = registry.getPlainChatClient();
      // 同一 id，updated_at 变新，模拟用户在设置页改了模型
      LlmProviderEntity refreshed = row(7L, ProviderKind.CHAT, "cipher");
      refreshed.setUpdatedAt(LocalDateTime.of(2026, 12, 9, 11, 0));
      when(providerRepository.findById(7L)).thenReturn(Optional.of(refreshed));
      assertThat(registry.getPlainChatClient()).isNotSameAs(before);
    }

    @Test
    @DisplayName("reload 清空缓存")
    void reloadClearsCache() {
      stubActiveChat();
      ChatClient before = registry.getPlainChatClient();
      registry.reload();
      assertThat(registry.getPlainChatClient()).isNotSameAs(before);
    }

    private void stubActiveChat() {
      when(bindingRepository.findByKind(ProviderKind.CHAT))
          .thenReturn(Optional.of(binding(ProviderKind.CHAT, 7L)));
      when(providerRepository.findById(7L))
          .thenReturn(Optional.of(row(7L, ProviderKind.CHAT, "cipher")));
      when(encryptionService.decrypt("nonce", "cipher")).thenReturn("sk-real");
    }
  }
```

需要 `binding(...)` / `row(...)` 从外层类移为 `private static`，或在 `@Nested` 内可见（JUnit 5 内部类可访问外部实例方法，因此保持实例方法即可，但 `setUp` 需要在外层跑，确认 `@BeforeEach` 对外部实例生效）。

- [ ] **Step 8: 编译并跑本模块测试**

Run:
```bash
./gradlew :app:compileJava --no-daemon
./gradlew :app:test --tests "interview.guide.common.ai.LlmProviderRegistryResolveTest" \
                    --tests "interview.guide.modules.llmprovider.*" --no-daemon
```
Expected: `compileJava` 可能因 `LlmProviderConfigService` / `LlmProviderBootstrapService` 仍引用 `LlmGlobalSettingRepository`、`entity.getModel()` 而失败——**这是预期的**，Task 6 修掉。若失败点仅在这两个文件内，记录后继续提交（`git commit` 时附注"WIP 编译依赖 Task 6"）；出现其他文件的编译错误说明本任务改漏了。

不依赖这两处即可通过的：`ProviderKindAndCodeTest`、`KindConfigCodecTest`、`ModelProviderCatalogTest` 必须全绿。

- [ ] **Step 9: 提交**

```bash
git add -A app/src/main/java/interview/guide/modules/llmprovider \
        app/src/main/java/interview/guide/common/ai/LlmProviderRegistry.java \
        app/src/test/java/interview/guide
git commit -m "feat(llm): 重建接入点实体并让 Registry 按 kind 解析生效配置

保留 String 参数的旧方法作为过渡委托，业务调用点在后续任务迁移。"
```

---

## 阶段三：配置管理 API 与调用点收敛

### Task 6: 重写配置服务、控制器与 DTO

**Files:**
- Modify: `.../service/LlmProviderConfigService.java`（约 1170 行 → 约 400 行）
- Modify: `.../controller/LlmProviderController.java`
- Modify: `.../service/ApiKeyEncryptionService.java:41-61`（启动期错误码）
- Modify: `app/src/main/java/interview/guide/common/exception/ErrorCode.java`
- Delete: `.../service/LlmProviderBootstrapService.java`
- Delete: `.../dto/ProviderDTO.java`、`CreateProviderRequest.java`、`UpdateProviderRequest.java`、`DefaultProviderDTO.java`、`AsrConfigDTO.java`、`AsrConfigRequest.java`、`TtsConfigDTO.java`、`TtsConfigRequest.java`
- Create: `.../dto/ProviderConfigDTO.java`、`SaveProviderConfigRequest.java`、`UpdateProviderConfigRequest.java`、`ActivateRequest.java`、`KindStatus.java`、`AiStatusResponse.java`、`VendorTemplateDTO.java`
- Test: `app/src/test/java/interview/guide/modules/llmprovider/service/LlmProviderConfigServiceTest.java`（重写）
- Modify: `app/src/main/java/interview/guide/common/config/LlmProviderProperties.java`
- Modify: `app/src/test/java/interview/guide/modules/llmprovider/service/LlmProviderEmbeddingConfigTest.java`

**Interfaces:**
- Consumes: Task 5 的 `LlmProviderRegistry.requireActive/findActive`、`LlmActiveBindingRepository`、`KindConfigCodec`、`LlmProviderRepository`、`ModelProviderCatalog`
- Produces:
  - `LlmProviderConfigService`：`List<ProviderConfigDTO> listConfigs()`、`ProviderConfigDTO getConfig(Long id)`、`Long saveConfig(SaveProviderConfigRequest)`、`void updateConfig(Long, UpdateProviderConfigRequest)`、`void deleteConfig(Long)`、`void activate(ActivateRequest)`、`AiStatusResponse status()`、`ProviderTestResult testConfig(Long id)`、`List<VendorTemplateDTO> catalog()`
  - `ProviderConfigDTO(Long id, ProviderKind kind, ProviderCode provider, String name, String baseUrl, String maskedApiKey, boolean active, KindConfig config)`
  - `SaveProviderConfigRequest(ProviderKind kind, ProviderCode provider, String name, String baseUrl, String apiKey, KindConfig config)`
  - `UpdateProviderConfigRequest(String name, String baseUrl, String apiKey, KindConfig config)`
  - `ActivateRequest(ProviderKind kind, Long id)`
  - `KindStatus(boolean configured, String provider, String name, String model)`、`AiStatusResponse(KindStatus chat, KindStatus embedding, KindStatus asr, KindStatus tts)`
  - `VendorTemplateDTO(String code, String label, String defaultBaseUrl, boolean requiresApiKey, List<ProviderKind> supportedKinds, Map<ProviderKind, String> defaultModels)`
  - `String maskApiKey(String)`（保留原语义：`abc***xyz`，短于等于 6 位一律 `***`）

- [ ] **Step 1: 写失败的测试（服务层）**

```java
package interview.guide.modules.llmprovider.service;

import interview.guide.common.ai.LlmProviderRegistry;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.llmprovider.dto.ActivateRequest;
import interview.guide.modules.llmprovider.dto.AiStatusResponse;
import interview.guide.modules.llmprovider.dto.SaveProviderConfigRequest;
import interview.guide.modules.llmprovider.model.AsrConfig;
import interview.guide.modules.llmprovider.model.ChatConfig;
import interview.guide.modules.llmprovider.model.KindConfigCodec;
import interview.guide.modules.llmprovider.model.LlmActiveBindingEntity;
import interview.guide.modules.llmprovider.model.LlmProviderEntity;
import interview.guide.modules.llmprovider.model.ProviderCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import interview.guide.modules.llmprovider.repository.LlmActiveBindingRepository;
import interview.guide.modules.llmprovider.repository.LlmProviderRepository;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("模型接入点配置管理")
class LlmProviderConfigServiceTest {

  @Mock private LlmProviderRepository providerRepository;
  @Mock private LlmActiveBindingRepository bindingRepository;
  @Mock private ApiKeyEncryptionService encryptionService;
  @Mock private LlmProviderRegistry registry;

  private final KindConfigCodec codec = new KindConfigCodec(new ObjectMapper());
  private LlmProviderConfigService service;

  @BeforeEach
  void setUp() {
    service = new LlmProviderConfigService(providerRepository, bindingRepository,
        encryptionService, codec, registry);
  }

  private ApiKeyEncryptionService.EncryptedValue encrypted() {
    return new ApiKeyEncryptionService.EncryptedValue("cipher", "nonce");
  }

  @Nested
  @DisplayName("新建接入点")
  class Create {

    @Test
    @DisplayName("同类型下重名被拒")
    void rejectsDuplicateNameWithinKind() {
      when(providerRepository.existsByKindAndName(ProviderKind.CHAT, "百炼"))
          .thenReturn(true);
      SaveProviderConfigRequest request = new SaveProviderConfigRequest(ProviderKind.CHAT,
          ProviderCode.DASHSCOPE, "百炼",
          "https://dashscope.aliyuncs.com/compatible-mode/v1", "sk-1",
          new ChatConfig("qwen4-max", 0.2));

      assertThatThrownBy(() -> service.saveConfig(request))
          .isInstanceOf(BusinessException.class)
          .hasMessageContaining("百炼");
    }

    @Test
    @DisplayName("不同类型允许同名")
    void sameNameAcrossKindsIsAllowed() {
      when(providerRepository.existsByKindAndName(any(), any())).thenReturn(false);
      when(encryptionService.encrypt("sk-1")).thenReturn(encrypted());

      service.saveConfig(new SaveProviderConfigRequest(ProviderKind.ASR,
          ProviderCode.DASHSCOPE, "百炼",
          "https://dashscope.aliyuncs.com/compatible-mode/v1", "sk-1",
          new AsrConfig("wss://realtime", "qwen3-asr-flash-realtime", "zh", "pcm", 16000,
              true, "server_vad", 0.0f, 2000)));

      ArgumentCaptor<LlmProviderEntity> captor = ArgumentCaptor.forClass(LlmProviderEntity.class);
      verify(providerRepository).save(captor.capture());
      assertThat(captor.getValue().getKind()).isEqualTo(ProviderKind.ASR);
      assertThat(captor.getValue().getName()).isEqualTo("百炼");
    }

    @Test
    @DisplayName("厂商不支持该类型时拒绝")
    void rejectsUnsupportedKind() {
      assertThatThrownBy(() -> service.saveConfig(new SaveProviderConfigRequest(
          ProviderKind.ASR, ProviderCode.DEEPSEEK, "ds 语音", "https://api.deepseek.com",
          "sk-1", new AsrConfig("wss://x", "m", "zh", "pcm", 16000,
              true, "server_vad", 0.0f, 2000))))
          .isInstanceOf(BusinessException.class)
          .hasMessageContaining("不支持");
    }

    @Test
    @DisplayName("免 key 厂商不强制填 apiKey")
    void acceptsBlankApiKeyForLocalProvider() {
      when(providerRepository.existsByKindAndName(any(), any())).thenReturn(false);

      service.saveConfig(new SaveProviderConfigRequest(ProviderKind.CHAT,
          ProviderCode.LMSTUDIO, "本地", "http://localhost:1234/v1", "  ",
          new ChatConfig("qwen2.5-7b-instruct", null)));

      verify(encryptionService, never()).encrypt(any());
      ArgumentCaptor<LlmProviderEntity> captor = ArgumentCaptor.forClass(LlmProviderEntity.class);
      verify(providerRepository).save(captor.capture());
      assertThat(captor.getValue().getApiKeyCiphertext()).isNull();
    }
  }

  @Nested
  @DisplayName("启用切换")
  class Activate {

    @Test
    @DisplayName("指针换到新行")
    void movesPointer() {
      when(providerRepository.findById(9L))
          .thenReturn(Optional.of(row(9L, ProviderKind.CHAT)));

      service.activate(new ActivateRequest(ProviderKind.CHAT, 9L));

      ArgumentCaptor<LlmActiveBindingEntity> captor =
          ArgumentCaptor.forClass(LlmActiveBindingEntity.class);
      verify(bindingRepository).save(captor.capture());
      assertThat(captor.getValue().getBindingId()).isEqualTo(9L);
      verify(registry).reload();
    }

    @Test
    @DisplayName("指向不存在或类型不符的行被拒")
    void rejectsMismatchedTarget() {
      when(providerRepository.findById(9L))
          .thenReturn(Optional.of(row(9L, ProviderKind.TTS)));

      assertThatThrownBy(() -> service.activate(new ActivateRequest(ProviderKind.CHAT, 9L)))
          .isInstanceOf(BusinessException.class);
      verify(bindingRepository, never()).save(any());
    }

    @Test
    @DisplayName("传 null 表示取消启用")
    void clearsPointer() {
      LlmActiveBindingEntity pointer = new LlmActiveBindingEntity();
      pointer.setKind(ProviderKind.CHAT);
      pointer.setBindingId(9L);
      when(bindingRepository.findByKind(ProviderKind.CHAT)).thenReturn(Optional.of(pointer));

      service.activate(new ActivateRequest(ProviderKind.CHAT, null));

      assertThat(pointer.getBindingId()).isNull();
      verify(bindingRepository).save(pointer);
    }
  }

  @Nested
  @DisplayName("删除")
  class Delete {

    @Test
    @DisplayName("删除生效行时同事务置空指针，不阻止删除")
    void deletingActiveRowClearsPointer() {
      when(providerRepository.findById(9L)).thenReturn(Optional.of(row(9L, ProviderKind.CHAT)));
      when(bindingRepository.clearByBindingId(eq(9L), any(LocalDateTime.class))).thenReturn(1);

      service.deleteConfig(9L);

      verify(bindingRepository).clearByBindingId(eq(9L), any(LocalDateTime.class));
      verify(providerRepository).deleteById(9L);
      verify(registry).reload();
    }

    @Test
    @DisplayName("删除不存在的行报业务错误")
    void deletingUnknownRowThrows() {
      when(providerRepository.findById(9L)).thenReturn(Optional.empty());
      assertThatThrownBy(() -> service.deleteConfig(9L))
          .isInstanceOf(BusinessException.class)
          .hasFieldOrPropertyWithValue("code", ErrorCode.PROVIDER_NOT_FOUND.getCode());
    }
  }

  @Nested
  @DisplayName("状态预检")
  class Status {

    @Test
    @DisplayName("status 直接复用 registry 的解析结果，避免两处判据")
    void mirrorsRegistryResolution() {
      when(registry.findActive(ProviderKind.CHAT))
          .thenReturn(Optional.of(new LlmProviderRegistry.ResolvedConfig(1L,
              ProviderCode.DASHSCOPE, "百炼对话",
              "https://dashscope.aliyuncs.com/compatible-mode/v1", "sk-1",
              new ChatConfig("qwen4-max", 0.2), LocalDateTime.now())));
      when(registry.findActive(ProviderKind.EMBEDDING)).thenReturn(Optional.empty());
      when(registry.findActive(ProviderKind.ASR)).thenReturn(Optional.empty());
      when(registry.findActive(ProviderKind.TTS)).thenReturn(Optional.empty());

      AiStatusResponse status = service.status();

      assertThat(status.chat().configured()).isTrue();
      assertThat(status.chat().name()).isEqualTo("百炼对话");
      assertThat(status.chat().model()).isEqualTo("qwen4-max");
      assertThat(status.embedding().configured()).isFalse();
      assertThat(status.asr().configured()).isFalse();
      assertThat(status.tts().configured()).isFalse();
    }
  }

  private LlmProviderEntity row(Long id, ProviderKind kind) {
    LlmProviderEntity entity = new LlmProviderEntity();
    entity.setId(id);
    entity.setKind(kind);
    entity.setProvider(ProviderCode.DASHSCOPE);
    entity.setName("接入点" + id);
    entity.setBaseUrl("https://dashscope.aliyuncs.com/compatible-mode/v1");
    entity.setApiKeyCiphertext("cipher");
    entity.setApiKeyNonce("nonce");
    entity.setConfig("{\"model\":\"qwen4-max\",\"temperature\":0.2}");
    entity.setUpdatedAt(LocalDateTime.now());
    return entity;
  }
}
```

- [ ] **Step 2: 运行测试确认失败**

Run: `./gradlew :app:test --tests "interview.guide.modules.llmprovider.service.LlmProviderConfigServiceTest" --no-daemon`
Expected: 编译失败（新 DTO / 新方法不存在）。

- [ ] **Step 3: 补错误码增删**

`ErrorCode.java`：
- 11xxx 段删除 `PROVIDER_DEFAULT_CANNOT_DELETE(11007, ...)`（:80）、`VOICE_CONFIG_READ_FAILED(11009, ...)`、`VOICE_CONFIG_WRITE_FAILED(11010, ...)`、`VOICE_CONFIG_TEST_FAILED(11011, ...)`（:82-84），并把 `MODULE_NOT_FOUND(11008, "模块不存在")` 结尾的分号补上。
- 段末新增：

```java
    MODULE_NOT_FOUND(11008, "模块不存在"),
    PROVIDER_ENCRYPTION_KEY_MISSING(11012, "APP_AI_CONFIG_ENCRYPTION_KEY 未配置");
```

- `PROVIDER_ALREADY_EXISTS` 文案改为 `"同一类型下名称已存在"`。

`ApiKeyEncryptionService.resolveConfiguredKey`（:49、:55）两处 `ErrorCode.PROVIDER_CONFIG_READ_FAILED` 换成 `ErrorCode.PROVIDER_ENCRYPTION_KEY_MISSING`——这是本次改造后唯一的启动硬门槛，文案必须直接指出缺哪个变量。

- [ ] **Step 4: 写新 DTO**

```java
package interview.guide.modules.llmprovider.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import interview.guide.modules.llmprovider.model.KindConfig;
import interview.guide.modules.llmprovider.model.ProviderCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import lombok.Builder;

@Builder
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ProviderConfigDTO(
    Long id,
    ProviderKind kind,
    ProviderCode provider,
    String name,
    String baseUrl,
    String maskedApiKey,
    boolean active,
    KindConfig config
) {
}
```

```java
package interview.guide.modules.llmprovider.dto;

import interview.guide.modules.llmprovider.model.KindConfig;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import interview.guide.modules.llmprovider.model.ProviderCode;
import interview.guide.modules.llmprovider.model.ProviderKind;

public record SaveProviderConfigRequest(
    @NotNull ProviderKind kind,
    @NotNull ProviderCode provider,
    @NotBlank String name,
    @NotBlank String baseUrl,
    String apiKey,
    @NotNull KindConfig config
) {
}
```

```java
package interview.guide.modules.llmprovider.dto;

import interview.guide.modules.llmprovider.model.KindConfig;

/** null 字段表示不修改；apiKey 传空串表示清除已保存的 key。 */
public record UpdateProviderConfigRequest(
    String name,
    String baseUrl,
    String apiKey,
    KindConfig config
) {
}
```

```java
package interview.guide.modules.llmprovider.dto;

import interview.guide.modules.llmprovider.model.ProviderKind;
import jakarta.validation.constraints.NotNull;

/** id 为 null 表示取消该类型的启用。 */
public record ActivateRequest(@NotNull ProviderKind kind, Long id) {
}
```

```java
package interview.guide.modules.llmprovider.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record KindStatus(
    boolean configured,
    String provider,
    String name,
    String model
) {
  public static KindStatus notConfigured() {
    return new KindStatus(false, null, null, null);
  }
}
```

```java
package interview.guide.modules.llmprovider.dto;

public record AiStatusResponse(
    KindStatus chat,
    KindStatus embedding,
    KindStatus asr,
    KindStatus tts
) {
}
```

```java
package interview.guide.modules.llmprovider.dto;

import interview.guide.modules.llmprovider.model.ModelProviderCatalog.VendorTemplate;
import interview.guide.modules.llmprovider.model.ProviderKind;
import java.util.List;
import java.util.Map;

public record VendorTemplateDTO(
    String code,
    String label,
    String defaultBaseUrl,
    boolean requiresApiKey,
    List<ProviderKind> supportedKinds,
    Map<ProviderKind, String> defaultModels
) {
  public static VendorTemplateDTO from(VendorTemplate template) {
    return new VendorTemplateDTO(template.code().name(), template.label(),
        template.defaultBaseUrl(), template.requiresApiKey(),
        List.copyOf(template.supportedKinds()), Map.copyOf(template.defaultModels()));
  }
}
```

`config` 字段是 `KindConfig`（接口）：Spring 序列化时按运行时类型输出字段，请求体反序列化需要按 `kind` 选 record —— Jackson 无法自动完成，因此 `SaveProviderConfigRequest.config` 在 Controller 层收到的是 `KindConfig`，但真正的类型判定放在 Service（见 Step 5 的 `resolveIncomingConfig`）。做法：`config` 声明为 `KindConfig`，由自定义 `KindConfigDeserializer` 读外层 `kind` 字段——**不采用**（record 反序列化拿不到兄弟字段，和 AttributeConverter 同一个限制）。改为：请求体里 `config` 用 `Map<String, Object>` 承载，Service 用 `codec.parse(kind, mapper.writeValueAsString(map))` 落型。

据此把 `SaveProviderConfigRequest` / `UpdateProviderConfigRequest` 的 `config` 类型改为 `Map<String, Object>`，并在 Step 1 的测试里相应把 `new ChatConfig(...)` 替换为 `Map.of("model", "qwen4-max", "temperature", 0.2)`：

```java
// SaveProviderConfigRequest
    Map<String, Object> config
// UpdateProviderConfigRequest
    Map<String, Object> config
```

对应测试改动（Step 1 里四处 `new ChatConfig(...)` / `new AsrConfig(...)` 传参处）：

```java
  private Map<String, Object> chatConfigJson() {
    return Map.of("model", "qwen4-max", "temperature", 0.2);
  }

  private Map<String, Object> asrConfigJson() {
    return Map.of("url", "wss://realtime", "model", "qwen3-asr-flash-realtime",
        "language", "zh", "format", "pcm", "sampleRate", 16000,
        "enableTurnDetection", true, "turnDetectionType", "server_vad",
        "turnDetectionThreshold", 0.0, "turnDetectionSilenceDurationMs", 2000);
  }
```

`ProviderConfigDTO.config` 保持 `KindConfig` 类型（出参方向无歧义）。

- [ ] **Step 5: 重写 `LlmProviderConfigService`**

整体替换为下述内容。类头与依赖：

```java
package interview.guide.modules.llmprovider.service;

import interview.guide.common.ai.ApiPathResolver;
import interview.guide.common.ai.LlmProviderRegistry;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.llmprovider.dto.ActivateRequest;
import interview.guide.modules.llmprovider.dto.AiStatusResponse;
import interview.guide.modules.llmprovider.dto.KindStatus;
import interview.guide.modules.llmprovider.dto.ProviderConfigDTO;
import interview.guide.modules.llmprovider.dto.ProviderTestResult;
import interview.guide.modules.llmprovider.dto.SaveProviderConfigRequest;
import interview.guide.modules.llmprovider.dto.UpdateProviderConfigRequest;
import interview.guide.modules.llmprovider.dto.VendorTemplateDTO;
import interview.guide.modules.llmprovider.model.KindConfig;
import interview.guide.modules.llmprovider.model.KindConfigCodec;
import interview.guide.modules.llmprovider.model.LlmActiveBindingEntity;
import interview.guide.modules.llmprovider.model.LlmProviderEntity;
import interview.guide.modules.llmprovider.model.ModelProviderCatalog;
import interview.guide.modules.llmprovider.model.ProviderCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import interview.guide.modules.llmprovider.repository.LlmActiveBindingRepository;
import interview.guide.modules.llmprovider.repository.LlmProviderRepository;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.InetAddressFilter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

@Service
@Slf4j
public class LlmProviderConfigService {

  private final LlmProviderRepository providerRepository;
  private final LlmActiveBindingRepository bindingRepository;
  private final ApiKeyEncryptionService encryptionService;
  private final KindConfigCodec configCodec;
  private final LlmProviderRegistry registry;
  private final ObjectMapper objectMapper;

  public LlmProviderConfigService(
      LlmProviderRepository providerRepository,
      LlmActiveBindingRepository bindingRepository,
      ApiKeyEncryptionService encryptionService,
      KindConfigCodec configCodec,
      LlmProviderRegistry registry,
      ObjectMapper objectMapper) {
    this.providerRepository = providerRepository;
    this.bindingRepository = bindingRepository;
    this.encryptionService = encryptionService;
    this.configCodec = configCodec;
    this.registry = registry;
    this.objectMapper = objectMapper;
  }
```

删除的旧内容（对照原文件）：`properties` / `globalSettingRepository` / `yamlPath` / `envPath` / `rwLock` / `voiceProperties` / `asrService` / `ttsService` 字段与两个构造器（:60-101）；`validateWritablePaths` / `ensureParentWritable`（:103-129）；所有 `*Legacy` 方法（:557-670）；`writeProviderToYaml` / `removeProviderFromYaml` / `writeDefaultProviderToYaml` / `writeAsrConfigToYaml` / `writeTtsConfigToYaml` / `mutateYamlText` / `writeEnvValue` / `updateEnvValue` / `removeFromEnv` / `toEnvKey`（:783-785、:877-1010 区间）；`getAsrConfig` / `getTtsConfig` / `updateAsrConfig` / `updateTtsConfig` / `testAsrConfig` / `getDefaultProvider` / `updateDefaultProvider` / `updateDefaultEmbeddingProvider` / `reloadProviders`；`ProviderRuntimeConfig` record（:1164）。

读方法：

```java
  public List<ProviderConfigDTO> listConfigs() {
    List<LlmActiveBindingEntity> pointers = bindingRepository.findAll();
    List<Long> activeIds = pointers.stream()
        .map(LlmActiveBindingEntity::getBindingId)
        .filter(java.util.Objects::nonNull)
        .toList();
    return providerRepository.findAllByOrderByKindAscNameAsc().stream()
        .map(row -> toDTO(row, activeIds.contains(row.getId())))
        .toList();
  }

  public ProviderConfigDTO getConfig(Long id) {
    LlmProviderEntity row = getRowOrThrow(id);
    boolean active = bindingRepository.findByKind(row.getKind())
        .map(pointer -> id.equals(pointer.getBindingId()))
        .orElse(false);
    return toDTO(row, active);
  }

  public AiStatusResponse status() {
    return new AiStatusResponse(
        kindStatus(ProviderKind.CHAT),
        kindStatus(ProviderKind.EMBEDDING),
        kindStatus(ProviderKind.ASR),
        kindStatus(ProviderKind.TTS));
  }

  /** 判据完全复用 registry，避免出现"横幅说已配置、调用时报 7006"。 */
  private KindStatus kindStatus(ProviderKind kind) {
    return registry.findActive(kind)
        .map(resolved -> new KindStatus(true, resolved.provider().name(),
            resolved.name(), resolved.config().model()))
        .orElseGet(KindStatus::notConfigured);
  }

  public List<VendorTemplateDTO> catalog() {
    return ModelProviderCatalog.all().stream().map(VendorTemplateDTO::from).toList();
  }

  private ProviderConfigDTO toDTO(LlmProviderEntity row, boolean active) {
    return ProviderConfigDTO.builder()
        .id(row.getId())
        .kind(row.getKind())
        .provider(row.getProvider())
        .name(row.getName())
        .baseUrl(row.getBaseUrl())
        .maskedApiKey(maskApiKey(encryptionService.decrypt(
            row.getApiKeyNonce(), row.getApiKeyCiphertext())))
        .active(active)
        .config(configCodec.parse(row.getKind(), row.getConfig()))
        .build();
  }

  private LlmProviderEntity getRowOrThrow(Long id) {
    return providerRepository.findById(id)
        .orElseThrow(() -> new BusinessException(ErrorCode.PROVIDER_NOT_FOUND,
            "接入点不存在，id=" + id));
  }

  String maskApiKey(String apiKey) {
    if (apiKey == null || apiKey.length() <= 6) {
      return apiKey == null ? null : "***";
    }
    return apiKey.substring(0, 3) + "***" + apiKey.substring(apiKey.length() - 3);
  }
```

写方法：

```java
  @Transactional
  public Long saveConfig(SaveProviderConfigRequest request) {
    ProviderKind kind = request.kind();
    ProviderCode provider = request.provider();
    if (!ModelProviderCatalog.supports(provider, kind)) {
      throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID,
          provider + " 不支持" + kind.label() + "类型的模型");
    }
    String name = requireNonBlank(request.name(), "name");
    if (providerRepository.existsByKindAndName(kind, name)) {
      throw new BusinessException(ErrorCode.PROVIDER_ALREADY_EXISTS,
          kind.label() + "类型下名称已存在: " + name);
    }
    KindConfig config = resolveConfig(kind, request.config());

    LlmProviderEntity entity = new LlmProviderEntity();
    entity.setKind(kind);
    entity.setProvider(provider);
    entity.setName(name);
    entity.setBaseUrl(requireNonBlank(request.baseUrl(), "baseUrl"));
    applyApiKey(entity, request.apiKey(), true);
    entity.setConfig(configCodec.write(config));

    providerRepository.save(entity);
    reloadRegistryAfterCommit();
    log.info("Created provider config: id={}, kind={}, name={}", entity.getId(), kind, name);
    return entity.getId();
  }

  @Transactional
  public void updateConfig(Long id, UpdateProviderConfigRequest request) {
    LlmProviderEntity row = getRowOrThrow(id);
    if (request.name() != null) {
      String name = requireNonBlank(request.name(), "name");
      if (!name.equals(row.getName())
          && providerRepository.existsByKindAndName(row.getKind(), name)) {
        throw new BusinessException(ErrorCode.PROVIDER_ALREADY_EXISTS,
            row.getKind().label() + "类型下名称已存在: " + name);
      }
      row.setName(name);
    }
    if (request.baseUrl() != null) {
      row.setBaseUrl(requireNonBlank(request.baseUrl(), "baseUrl"));
    }
    if (request.config() != null) {
      row.setConfig(configCodec.write(resolveConfig(row.getKind(), request.config())));
    }
    if (request.apiKey() != null) {
      // 空串 = 清除已保存 key；null = 不动。前端"清除密钥"按钮依赖该语义。
      applyApiKey(row, request.apiKey(), false);
    }
    providerRepository.save(row);
    reloadRegistryAfterCommit();
    log.info("Updated provider config: id={}", id);
  }

  private void applyApiKey(LlmProviderEntity row, String apiKey, boolean requiredWhenConfigured) {
    String trimmed = apiKey == null ? null : apiKey.trim();
    if (trimmed == null || trimmed.isEmpty()) {
      if (requiredWhenConfigured && ModelProviderCatalog.requiresApiKey(row.getProvider())) {
        throw new BusinessException(ErrorCode.BAD_REQUEST,
            row.getProvider() + " 需要填写 API Key");
      }
      row.setApiKeyCiphertext(null);
      row.setApiKeyNonce(null);
      return;
    }
    ApiKeyEncryptionService.EncryptedValue encrypted = encryptionService.encrypt(trimmed);
    row.setApiKeyCiphertext(encrypted.ciphertext());
    row.setApiKeyNonce(encrypted.nonce());
  }

  private KindConfig resolveConfig(ProviderKind kind, Map<String, Object> raw) {
    if (raw == null || raw.isEmpty()) {
      throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID,
          kind.label() + "配置不能为空");
    }
    return configCodec.parse(kind, objectMapper.writeValueAsString(raw));
  }

  private String requireNonBlank(String value, String field) {
    if (value == null || value.isBlank()) {
      throw new BusinessException(ErrorCode.BAD_REQUEST, field + " 不能为空");
    }
    return value.trim();
  }

  @Transactional
  public void activate(ActivateRequest request) {
    LlmActiveBindingEntity pointer = bindingRepository.findByKind(request.kind())
        .orElseGet(() -> newBinding(request.kind()));
    if (request.id() == null) {
      pointer.setBindingId(null);
    } else {
      LlmProviderEntity target = getRowOrThrow(request.id());
      if (target.getKind() != request.kind()) {
        throw new BusinessException(ErrorCode.PROVIDER_CONFIG_INVALID,
            "接入点 " + request.id() + " 的类型是" + target.getKind().label()
                + "，不能启用为" + request.kind().label());
      }
      pointer.setBindingId(request.id());
    }
    bindingRepository.save(pointer);
    reloadRegistryAfterCommit();
    log.info("Active binding updated: kind={}, id={}", request.kind(), request.id());
  }

  private LlmActiveBindingEntity newBinding(ProviderKind kind) {
    LlmActiveBindingEntity entity = new LlmActiveBindingEntity();
    entity.setKind(kind);
    return entity;
  }

  @Transactional
  public void deleteConfig(Long id) {
    LlmProviderEntity row = getRowOrThrow(id);
    int cleared = bindingRepository.clearByBindingId(id, LocalDateTime.now());
    providerRepository.delete(row);
    log.info("Deleted provider config: id={}, kind={}, pointersCleared={}",
        id, row.getKind(), cleared);
    reloadRegistryAfterCommit();
  }
```

**删除生效行不阻止**，与原 `PROVIDER_DEFAULT_CANNOT_DELETE` 行为不同——这是设计文档 §1.3 的既定语义。

`registry.reload()` 必须在事务提交后执行，否则并发请求会在提交前读到旧快照并重建客户端（原 :404 的缺陷）：

```java
  private void reloadRegistryAfterCommit() {
    if (!TransactionSynchronizationManager.isSynchronizationActive()) {
      registry.reload();
      return;
    }
    TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
      @Override
      public void afterCommit() {
        registry.reload();
      }
    });
  }
```

连通性测试：保留原 `doTestProvider` 的 HTTP 逻辑但改为**不持锁**、按 id 取行、按 kind 分派：

```java
  public ProviderTestResult testConfig(Long id) {
    LlmProviderEntity row = getRowOrThrow(id);
    KindConfig config = configCodec.parse(row.getKind(), row.getConfig());
    String apiKey = encryptionService.decrypt(row.getApiKeyNonce(), row.getApiKeyCiphertext());
    return switch (row.getKind()) {
      case CHAT -> testChatCompletion(row, (interview.guide.modules.llmprovider.model.ChatConfig) config, apiKey);
      case EMBEDDING -> testEmbedding(row, (interview.guide.modules.llmprovider.model.EmbeddingConfig) config, apiKey);
      case ASR -> testReachable(row, config.model(), "wss");
      case TTS -> testReachable(row, config.model(), "wss");
    };
  }
```

按 AGENTS.md "避免内联全限定类名"，把 `ChatConfig` / `EmbeddingConfig` 加进入口 import 后改写这四行。`testChatCompletion` 复用原 `buildConnectivityTestUrls` / `buildConnectivityTestRequestBody` / `doTestProvider` 的主体（:719-741、:789-876），只把 `config.model()` 换成入参 model；`testEmbedding` 用 `POST {base}/embeddings`，body `{"model": m, "input": "ping"}`，响应 `data[0].embedding` 长度必须等于 `EmbeddingConfig.dimensions()`，不等时返回 `success=false` 并说明"返回维度 X 与配置 1024 不一致"；`testReachable` 与原 `testAsrConfig` 的 TCP 探测一致（URI → host/port → `Socket.connect(5000)`），并在 message 里保留"尚未验证 API Key 与模型能力"这句——它如实描述了探测范围。三个方法都不得在锁内，也不得有 `@Transactional`（HTTP 不进事务）。

- [ ] **Step 6: 重写 Controller**

`LlmProviderController.java` 全文替换：

```java
package interview.guide.modules.llmprovider.controller;

import interview.guide.common.annotation.RateLimit;
import interview.guide.common.result.Result;
import interview.guide.modules.llmprovider.dto.ActivateRequest;
import interview.guide.modules.llmprovider.dto.AiStatusResponse;
import interview.guide.modules.llmprovider.dto.ProviderConfigDTO;
import interview.guide.modules.llmprovider.dto.ProviderTestResult;
import interview.guide.modules.llmprovider.dto.SaveProviderConfigRequest;
import interview.guide.modules.llmprovider.dto.UpdateProviderConfigRequest;
import interview.guide.modules.llmprovider.dto.VendorTemplateDTO;
import interview.guide.modules.llmprovider.model.ProviderKind;
import interview.guide.modules.llmprovider.service.LlmProviderConfigService;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/llm-provider")
@RequiredArgsConstructor
public class LlmProviderController {

  private final LlmProviderConfigService configService;

  @GetMapping("/configs")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 30)
  public Result<List<ProviderConfigDTO>> list(@RequestParam(required = false) ProviderKind kind) {
    List<ProviderConfigDTO> configs = configService.listConfigs();
    return Result.success(kind == null
        ? configs
        : configs.stream().filter(config -> config.kind() == kind).toList());
  }

  @GetMapping("/configs/{id}")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 30)
  public Result<ProviderConfigDTO> get(@PathVariable Long id) {
    return Result.success(configService.getConfig(id));
  }

  @PostMapping("/configs")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
  public Result<Long> create(@RequestBody @Valid SaveProviderConfigRequest request) {
    return Result.success(configService.saveConfig(request));
  }

  @PutMapping("/configs/{id}")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
  public Result<Void> update(@PathVariable Long id,
      @RequestBody UpdateProviderConfigRequest request) {
    configService.updateConfig(id, request);
    return Result.success();
  }

  @DeleteMapping("/configs/{id}")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 5)
  public Result<Void> delete(@PathVariable Long id) {
    configService.deleteConfig(id);
    return Result.success();
  }

  @PutMapping("/active")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 10)
  public Result<Void> activate(@RequestBody @Valid ActivateRequest request) {
    configService.activate(request);
    return Result.success();
  }

  @PostMapping("/configs/{id}/test")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 10)
  public Result<ProviderTestResult> test(@PathVariable Long id) {
    return Result.success(configService.testConfig(id));
  }

  @GetMapping("/status")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 60)
  public Result<AiStatusResponse> status() {
    return Result.success(configService.status());
  }

  @GetMapping("/catalog")
  @RateLimit(dimension = RateLimit.Dimension.GLOBAL, count = 30)
  public Result<List<VendorTemplateDTO>> catalog() {
    return Result.success(configService.catalog());
  }
}
```

删除 `POST /reload`：客户端缓存在写操作后自动失效，人工触发端点已无必要，留着只会掩盖"reload 时机错误"这类缺陷。

- [ ] **Step 7: 删播种服务、裁剪 properties、修受影响测试**

```bash
git rm app/src/main/java/interview/guide/modules/llmprovider/service/LlmProviderBootstrapService.java \
       app/src/main/java/interview/guide/modules/llmprovider/dto/ProviderDTO.java \
       app/src/main/java/interview/guide/modules/llmprovider/dto/CreateProviderRequest.java \
       app/src/main/java/interview/guide/modules/llmprovider/dto/UpdateProviderRequest.java \
       app/src/main/java/interview/guide/modules/llmprovider/dto/DefaultProviderDTO.java \
       app/src/main/java/interview/guide/modules/llmprovider/dto/AsrConfigDTO.java \
       app/src/main/java/interview/guide/modules/llmprovider/dto/AsrConfigRequest.java \
       app/src/main/java/interview/guide/modules/llmprovider/dto/TtsConfigDTO.java \
       app/src/main/java/interview/guide/modules/llmprovider/dto/TtsConfigRequest.java \
       app/src/test/java/interview/guide/modules/llmprovider/service/LlmProviderEmbeddingConfigTest.java
```

`LlmProviderProperties.java` 删除 `defaultProvider`(:14)、`defaultEmbeddingProvider`(:15)、`embeddingDimensions`(:16)、`providers`(:17)、`configYamlPath`(:19)、`configEnvPath`(:20) 与内部类 `ProviderConfig`(:24-32)；保留 `security`、`advisors`。

`app/src/test/resources/application-unittest.yml` 与 `application-rag-eval.yml` 删除本文件里 `app.ai.providers.*` / `default-provider` / `default-embedding-provider` / `embedding-dimensions` 各段（上一轮为分环境迁移而加的骨架随播种取消一并作废）。注意 `app.ai.security.api-key-encryption-key` 必须留一个测试值，否则 `ApiKeyEncryptionService.init()` 会在需要它的测试里失败：

```yaml
app:
  ai:
    security:
      api-key-encryption-key: unittest-only-encryption-key
```

`LlmProviderRegistry` 内 `resolveEmbeddingDimensions` 已删，`LlmEmbeddingConfig.java:22,27` 改为：

```java
        return registry.getEmbeddingModel().call(request);
        ...
        return registry.getEmbeddingModel().embed(document);
```

- [ ] **Step 8: 编译并跑测试**

Run:
```bash
./gradlew :app:compileJava --no-daemon
./gradlew :app:test --tests "interview.guide.modules.llmprovider.*" --no-daemon
```
Expected: `compileJava` 通过（若报 `getChatClientOrDefault(String)` 之类，说明 Task 5 的委托漏了一个，补齐即可）；`llmprovider` 包测试全绿。

- [ ] **Step 9: 提交**

```bash
git add -A app/src/main/java/interview/guide app/src/test
git commit -m "feat(llm): 配置管理改为按类型接入点，取消启动播种与落盘写回

删除 llm-providers.yml/.env 写回路径（无处读取，语音配置重启即丢），
registry.reload 改为事务提交后触发。"
```

### Task 7: 调用点迁移到无参解析并删除过渡方法

**Files:**
- Modify: `.../modules/resume/service/ResumeGradingService.java:106`
- Modify: `.../modules/interview/skill/InterviewSkillService.java:189`
- Modify: `.../modules/knowledgebase/service/KnowledgeBaseQueryService.java:99`
- Modify: `.../modules/knowledgebase/service/KnowledgeBaseQuestionGenerationService.java:121`
- Modify: `.../modules/knowledgebase/service/InterviewSessionService.java:595`（路径 `modules/interview/service/InterviewSessionService.java`）
- Modify: `.../modules/interview/listener/EvaluateStreamConsumer.java:136`
- Modify: `.../modules/interview/service/InterviewQuestionService.java:134`
- Modify: `.../modules/interviewschedule/service/InterviewParseService.java:306`
- Modify: `.../modules/voiceinterview/service/DashscopeLlmService.java:41,81`
- Modify: `.../modules/voiceinterview/service/VoiceInterviewEvaluationService.java:70`
- Modify: `.../modules/voiceinterview/context/VoiceContextCompressor.java:290-292`
- Modify: `.../common/ai/LlmProviderRegistry.java`（删 `@Deprecated` 委托）
- Test: 修 `KnowledgeBaseQueryServiceTest`、`QuestionGenerationAsyncTest`、`VoiceContextCompressorTest`、`VoiceContextSummaryProgressTest`、`VoiceContextEvaluationTest`、`DashscopeLlmServiceTest`、`InterviewSessionIdempotencyTest`、`VoiceInterviewIntegrationTest` 中的 stub

**Interfaces:**
- Consumes: Task 5 的无参 `getChatClient()` / `getPlainChatClient()` / `getVoiceChatClient()` / `getEmbeddingModel()`
- Produces: `LlmProviderRegistry` 只暴露无参方法；`llm_provider` 列的写入语义在 `InterviewSessionService` 与 `VoiceInterviewService` 里明确为"记录当时生效的厂商名"

- [ ] **Step 1: 机械替换调用**

```bash
grep -rn "getChatClientOrDefault\|getDefaultChatClient()\|getPlainChatClient(\|getVoiceChatClient(\|getEmbeddingModel(\|getDefaultEmbeddingModel()" app/src/main/java
```

逐处按表替换（参数一律丢弃）：

| 位置 | 原调用 | 新调用 |
|---|---|---|
| ResumeGradingService.java:106 | `getDefaultChatClient()` | `getChatClient()` |
| InterviewSkillService.java:189 | `getDefaultChatClient()` | `getChatClient()` |
| KnowledgeBaseQueryService.java:99 | `getPlainChatClient()` | 不变 |
| KnowledgeBaseQuestionGenerationService.java:121 | `getPlainChatClient(config.llmProvider())` | `getPlainChatClient()` |
| InterviewQuestionService.java:134 | `getPlainChatClient(llmProvider)` | `getPlainChatClient()` |
| InterviewSessionService.java:595 | `getChatClientOrDefault(provider)` | `getChatClient()` |
| EvaluateStreamConsumer.java:136 | `getChatClientOrDefault(provider)` | `getChatClient()` |
| InterviewParseService.java:306 | `getChatClientOrDefault(provider)` | `getChatClient()` |
| DashscopeLlmService.java:41,81 | `getVoiceChatClient(provider)` | `getVoiceChatClient()` |
| VoiceInterviewEvaluationService.java:70 | `getChatClientOrDefault(provider)` | `getChatClient()` |
| VoiceContextCompressor.java:290-292 | 三元判断 `llmProvider == null ? getPlainChatClient() : getPlainChatClient(llmProvider)` | `getPlainChatClient()` |
| LlmEmbeddingConfig.java:22,27 | `getDefaultEmbeddingModel()` | `getEmbeddingModel()` |

`InterviewParseService.java:306` 的入参原本是 `source`（来源标识，不是 provider id），属于既有缺陷：`getChatClientOrDefault` 内部 `resolveProviderId` 对非空值直接当 id 用，最终会走到 `IllegalArgumentException("Unknown LLM provider")`。改成 `getChatClient()` 后该路径不再存在；把 `parseWithAI` 的 `provider` 形参与其调用点（:116 传入的 `source`）一起删掉，避免留下无用参数。

若某方法只剩"取 client"一件事，例如 `VoiceContextCompressor` 的三元，整段收敛为一行：

```java
        ChatClient chatClient = llmProviderRegistry.getPlainChatClient();
```

- [ ] **Step 2: 记录会话所用厂商**

`InterviewSessionService` 与 `VoiceInterviewService` 创建会话时把 `llm_provider` 写成实际生效的厂商名，而不是请求参数或实体默认值 `"dashscope"`：

```java
        entity.setLmProvider(registry.requireActive(ProviderKind.CHAT).provider().name());
```

`InterviewSessionEntity.java:107` 与 `VoiceInterviewSessionEntity.java:61-63` 的字段初始值 `= "dashscope"` 改为 `= null`（未创建成功前不该有厂商）。列长度 50 不动，仍存 `ProviderCode.name()`。

- [ ] **Step 3: 删除过渡方法**

`LlmProviderRegistry.java` 里 Step 5(Task 5) 新增的 7 个 `@Deprecated(forRemoval = true)` 方法整段删除。

- [ ] **Step 4: 修受影响测试的 stub**

`Mockito` 的 stub 跟着签名改。示例（`VoiceContextCompressorTest.java:60,147,238,264,517,529`）：

```java
        when(llmProviderRegistry.getPlainChatClient()).thenReturn(chatClient);
```

`QuestionGenerationAsyncTest.java:127` 的 `nullable(String.class)` 参数匹配器删除：

```java
        when(registry.getPlainChatClient()).thenReturn(chatClient);
```

`DashscopeLlmServiceTest.java:95`：

```java
        when(registry.getVoiceChatClient()).thenReturn(chatClient);
```

`KnowledgeBaseQueryServiceTest.java:85,110,127,714,730,747`：把 `verify(registry, never()).getDefaultChatClient()` 换成 `verify(registry, never()).getChatClient()`。

- [ ] **Step 5: 全量后端测试**

Run: `./gradlew :app:test --no-daemon`
Expected: 全绿。已知例外：`VoiceInterviewServiceTest`、`VoiceInterviewServicePauseTest`、`VoiceInterviewPromptServiceTest` 已 `@Disabled`；限流测试需要真实 Redis，在当前环境会失败——记录失败项名称，确认与本次改动无关（这些类不 import `LlmProviderRegistry`），不要为了让套件通过而放宽断言。

- [ ] **Step 6: 提交**

```bash
git add -A app/src
git commit -m "refactor(llm): 业务调用点改为按生效配置取客户端

移除 provider 字符串选型的过渡重载，会话记录实际使用的厂商。"
```

---

## 阶段四：入口拒绝、异步兜底与语音迁库

### Task 8: AiAvailabilityGuard 与 9 个业务入口

**Files:**
- Create: `.../modules/llmprovider/service/AiAvailabilityGuard.java`
注意这几个模块的 Controller 直接在包根，没有 `controller/` 子包（只有 voiceinterview 和 llmprovider 有）：

- Modify: `modules/resume/ResumeController.java:49,117`
- Modify: `modules/knowledgebase/KnowledgeBaseController.java:93,103,153,210`
- Modify: `modules/knowledgebase/KnowledgeBaseInterviewController.java:57`
- Modify: `modules/knowledgebase/RagChatController.java:43,114`
- Modify: `modules/interview/InterviewController.java:62,91,142`
- Modify: `modules/interviewschedule/InterviewScheduleController.java:48`
- Modify: `modules/voiceinterview/controller/VoiceInterviewController.java:57,187`
- Test: `app/src/test/java/interview/guide/modules/llmprovider/service/AiAvailabilityGuardTest.java`

**Interfaces:**
- Consumes: `LlmProviderRegistry.requireActive(ProviderKind)`（Task 5）、`ErrorCode.AI_NOT_CONFIGURED`（Task 2）
- Produces: `AiAvailabilityGuard.require(ProviderKind... kinds)`，未配置时抛 `BusinessException(AI_NOT_CONFIGURED)`，由 `GlobalExceptionHandler.java:33-35` 转成 HTTP 200 + `Result.error(7006, message)`

- [ ] **Step 1: 写失败的测试**

```java
package interview.guide.modules.llmprovider.service;

import interview.guide.common.ai.LlmProviderRegistry;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AI 服务可用性守卫")
class AiAvailabilityGuardTest {

  @Mock
  private LlmProviderRegistry registry;

  @InjectMocks
  private AiAvailabilityGuard guard;

  @Test
  @DisplayName("缺少任一所需类型即抛 7006，并指明是哪一个")
  void throwsForMissingKind() {
    when(registry.findActive(ProviderKind.CHAT)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> guard.require(ProviderKind.CHAT))
        .isInstanceOf(BusinessException.class)
        .hasMessageContaining("对话")
        .hasFieldOrPropertyWithValue("code", ErrorCode.AI_NOT_CONFIGURED.getCode());
  }

  @Test
  @DisplayName("按顺序检查，先失败的类型决定提示文案")
  void reportsFirstMissing() {
    when(registry.findActive(ProviderKind.CHAT)).thenReturn(Optional.of(
        new LlmProviderRegistry.ResolvedConfig(1L,
            interview.guide.modules.llmprovider.model.ProviderCode.DASHSCOPE, "对话",
            "https://x", "k", new interview.guide.modules.llmprovider.model.ChatConfig("m", null),
            java.time.LocalDateTime.now())));
    when(registry.findActive(ProviderKind.ASR)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> guard.require(ProviderKind.CHAT, ProviderKind.ASR))
        .hasMessageContaining("语音识别");
  }

  @Test
  @DisplayName("全部就绪时不做任何拦截")
  void passesWhenAllConfigured() {
    for (ProviderKind kind : ProviderKind.values()) {
      when(registry.findActive(kind)).thenReturn(Optional.of(
          new LlmProviderRegistry.ResolvedConfig(1L,
              interview.guide.modules.llmprovider.model.ProviderCode.DASHSCOPE, "x",
              "https://x", "k", new interview.guide.modules.llmprovider.model.ChatConfig("m", null),
              java.time.LocalDateTime.now())));
    }

    guard.require(ProviderKind.values());

    verify(registry, never()).requireActive(ProviderKind.CHAT);
  }
}
```

`ProviderCode` / `ChatConfig` 在测试里直接 import 使用，不要内联全限定名——上面写成全限定只是为了说明来源，落地时补：

```java
import interview.guide.modules.llmprovider.model.ChatConfig;
import interview.guide.modules.llmprovider.model.ProviderCode;
```

- [ ] **Step 2: 运行测试确认失败**

Run: `./gradlew :app:test --tests "interview.guide.modules.llmprovider.service.AiAvailabilityGuardTest" --no-daemon`
Expected: 编译失败 `cannot find symbol AiAvailabilityGuard`。

- [ ] **Step 3: 写守卫**

```java
package interview.guide.modules.llmprovider.service;

import interview.guide.common.ai.LlmProviderRegistry;
import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.modules.llmprovider.model.ProviderKind;
import org.springframework.stereotype.Component;

/**
 * 业务入口的前置检查：所需模型类型未配置时直接抛 7006，
 * 避免任务入了队列才在消费者里失败。
 */
@Component
public class AiAvailabilityGuard {

  private final LlmProviderRegistry registry;

  public AiAvailabilityGuard(LlmProviderRegistry registry) {
    this.registry = registry;
  }

  public void require(ProviderKind... kinds) {
    for (ProviderKind kind : kinds) {
      if (registry.findActive(kind).isEmpty()) {
        throw new BusinessException(ErrorCode.AI_NOT_CONFIGURED,
            "尚未配置" + kind.label() + "服务，请先在设置页完成配置");
      }
    }
  }

  public boolean isReady(ProviderKind kind) {
    return registry.findActive(kind).isPresent();
  }
}
```

- [ ] **Step 4: 接入各入口**

每个 Controller 增加 `private final AiAvailabilityGuard aiAvailabilityGuard;`（`@RequiredArgsConstructor` 已在类上，只需加字段），并在方法体第一行调用。逐端点：

```java
    // ResumeController.upload (:49) 与 reanalyze (:117)
    aiAvailabilityGuard.require(ProviderKind.CHAT);

    // KnowledgeBaseController.upload (:153) 与 revectorize (:210)
    aiAvailabilityGuard.require(ProviderKind.EMBEDDING);

    // KnowledgeBaseController.query (:93) 与 queryStream (:103)
    aiAvailabilityGuard.require(ProviderKind.CHAT, ProviderKind.EMBEDDING);

    // KnowledgeBaseInterviewController.generateQuestions (:57)
    aiAvailabilityGuard.require(ProviderKind.CHAT);

    // RagChatController.createSession (:43) 与 streamMessage (:114)
    aiAvailabilityGuard.require(ProviderKind.CHAT, ProviderKind.EMBEDDING);

    // InterviewController.createSession (:62)、submitAnswer (:91)、completeInterview (:142)
    aiAvailabilityGuard.require(ProviderKind.CHAT);

    // InterviewScheduleController.parse (:48)
    aiAvailabilityGuard.require(ProviderKind.CHAT);

    // VoiceInterviewController.createSession (:57)
    aiAvailabilityGuard.require(ProviderKind.CHAT, ProviderKind.ASR, ProviderKind.TTS);

    // VoiceInterviewController.evaluation (:187)
    aiAvailabilityGuard.require(ProviderKind.CHAT);
```

语音那条必须挡在建会话的 HTTP 请求上：`/ws/voice-interview/{sessionId}` 握手成功、开始录音后才发现 ASR 无 key，只表现为"连接断开"，用户无法归因。

SSE 端点（`queryStream`）抛 `BusinessException` 时仍是普通 HTTP 响应，因为异常发生在 `SseEmitter` 返回之前——确认守卫是方法体第一句，先于任何 emitter 创建。

- [ ] **Step 5: 编译并跑测试**

Run: `./gradlew :app:test --tests "interview.guide.modules.llmprovider.*" --no-daemon && ./gradlew :app:compileJava --no-daemon`
Expected: PASS 且编译通过。

- [ ] **Step 6: 提交**

```bash
git add -A app/src
git commit -m "feat(llm): AI 服务未配置时在业务入口返回 7006"
```

### Task 9: 异步消费者的不可重试分支

**Files:**
- Modify: `app/src/main/java/interview/guide/common/async/AbstractStreamConsumer.java:96,132-143`
- Test: `app/src/test/java/interview/guide/common/async/AbstractStreamConsumerRetryTest.java`

**Interfaces:**
- Consumes: `BusinessException.getCode()`、`ErrorCode.AI_NOT_CONFIGURED`
- Produces: `protected boolean isNonRetryable(Exception e)`（默认 `false`）；`processMessage` 由 `private` 改为包级可见，以便同包测试直接驱动

- [ ] **Step 1: 写失败的测试**

现有测试无法覆盖这段逻辑，因为 `processMessage` 是 private、只能经 Redis 回调触达。改可见性后用一个最小消费者子类直接调用。

```java
package interview.guide.common.async;

import interview.guide.common.exception.BusinessException;
import interview.guide.common.exception.ErrorCode;
import interview.guide.infrastructure.redis.RedisService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.redisson.api.stream.StreamMessageId;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("流消费者失败重试策略")
class AbstractStreamConsumerRetryTest {

  private RedisService redisService;

  @BeforeEach
  void setUp() {
    redisService = Mockito.mock(RedisService.class);
  }

  /** 记录模板方法调用的最小消费者。 */
  private static class RecordingConsumer extends AbstractStreamConsumer<String> {

    private final RuntimeException businessError;
    private final List<String> calls = new ArrayList<>();

    RecordingConsumer(RedisService redisService, RuntimeException businessError) {
      super(redisService);
      this.businessError = businessError;
    }

    @Override protected String taskDisplayName() { return "测试任务"; }
    @Override protected String streamKey() { return "test-stream"; }
    @Override protected String groupName() { return "test-group"; }
    @Override protected String consumerPrefix() { return "test-"; }
    @Override protected String threadName() { return "test-thread"; }
    @Override protected String parsePayload(StreamMessageId id, Map<String, String> data) {
      return data.get("payload");
    }
    @Override protected String payloadIdentifier(String payload) { return payload; }
    @Override protected void markProcessing(String payload) { calls.add("markProcessing"); }
    @Override protected void processBusiness(String payload) { throw businessError; }
    @Override protected void markCompleted(String payload) { calls.add("markCompleted"); }
    @Override protected void markFailed(String payload, String error) {
      calls.add("markFailed:" + error);
    }
    @Override protected void retryMessage(String payload, int retryCount) {
      calls.add("retryMessage:" + retryCount);
    }
  }

  private Map<String, String> data(int retryCount) {
    return Map.of("payload", "task-1", "retryCount", String.valueOf(retryCount));
  }

  @Test
  @DisplayName("AI 未配置不再重投，直接标记失败")
  void doesNotRetryWhenAiNotConfigured() {
    RecordingConsumer consumer = new RecordingConsumer(redisService,
        new BusinessException(ErrorCode.AI_NOT_CONFIGURED, "尚未配置对话服务，请先在设置页完成配置"));

    consumer.processMessage(StreamMessageId.NEVER_DELIVERED, data(0));

    assertThat(consumer.calls).noneMatch(call -> call.startsWith("retryMessage"));
    assertThat(consumer.calls).anyMatch(call -> call.startsWith("markFailed"));
    assertThat(consumer.calls).anyMatch(call -> call.contains("设置页"));
  }

  @Test
  @DisplayName("其他 AI 错误仍在重试预算内重投")
  void stillRetriesTransientAiError() {
    RecordingConsumer consumer = new RecordingConsumer(redisService,
        new BusinessException(ErrorCode.AI_SERVICE_TIMEOUT, "超时"));

    consumer.processMessage(StreamMessageId.NEVER_DELIVERED, data(0));

    assertThat(consumer.calls).contains("retryMessage:1");
    assertThat(consumer.calls).noneMatch(call -> call.startsWith("markFailed"));
  }

  @Test
  @DisplayName("重试预算耗尽后仍标记失败")
  void marksFailedAfterBudgetExhausted() {
    RecordingConsumer consumer = new RecordingConsumer(redisService,
        new BusinessException(ErrorCode.AI_SERVICE_TIMEOUT, "超时"));
    int exhausted = interview.guide.common.constant.AsyncTaskStreamConstants.MAX_RETRY_COUNT;

    consumer.processMessage(StreamMessageId.NEVER_DELIVERED, data(exhausted));

    assertThat(consumer.calls).noneMatch(call -> call.startsWith("retryMessage"));
    assertThat(consumer.calls).anyMatch(call -> call.startsWith("markFailed"));
  }
}
```

`AsyncTaskStreamConstants.FIELD_RETRY_COUNT` 的键名若不是 `"retryCount"`，把 `data(...)` 里的字面量换成该常量（`Map.of(AsyncTaskStreamConstants.FIELD_RETRY_COUNT, ...)`）——落地时以常量为准，不要写字面量。

- [ ] **Step 2: 运行测试确认失败**

Run: `./gradlew :app:test --tests "interview.guide.common.async.AbstractStreamConsumerRetryTest" --no-daemon`
Expected: 编译失败（`processMessage` 不可见），或第一个用例失败：实际调用了 `retryMessage:1`。

- [ ] **Step 3: 改基类**

`processMessage` 去掉 `private`（:96），改为包级：

```java
    void processMessage(StreamMessageId messageId, Map<String, String> data) {
```

catch 块（:132-143）改为先判不可重试：

```java
        } catch (Exception e) {
            log.error("{} task failed: {}, error={}", taskDisplayName(), payloadIdentifier(payload),
                ErrorLogSanitizer.summarize(e), ErrorLogSanitizer.forLogging(e));
            if (isNonRetryable(e)) {
                markFailed(payload, truncateError(
                    taskDisplayName() + " 未执行：" + e.getMessage()));
            } else if (retryCount < AsyncTaskStreamConstants.MAX_RETRY_COUNT) {
                retryMessage(payload, retryCount + 1);
            } else {
                markFailed(payload, truncateError(
                    taskDisplayName() + " failed after retry " + retryCount
                ));
            }
            ackMessage(messageId);
        }
```

新增可覆写的钩子（放在 `parseRetryCount` 之前）：

```java
    /**
     * 重投也必然失败的错误。未配置 AI 服务属于此类：用户不在设置页补配置，
     * 重试多少次都是同一结果，还会在队列里空转数分钟。
     */
    protected boolean isNonRetryable(Exception e) {
        return e instanceof BusinessException business
            && ErrorCode.AI_NOT_CONFIGURED.getCode().equals(business.getCode());
    }
```

补 import：`interview.guide.common.exception.BusinessException`、`interview.guide.common.exception.ErrorCode`。

- [ ] **Step 4: 运行测试确认通过**

Run: `./gradlew :app:test --tests "interview.guide.common.async.AbstractStreamConsumerRetryTest" --no-daemon`
Expected: PASS（3 个测试）

- [ ] **Step 5: 提交**

```bash
git add app/src/main/java/interview/guide/common/async/AbstractStreamConsumer.java \
        app/src/test/java/interview/guide/common/async/AbstractStreamConsumerRetryTest.java
git commit -m "fix(async): AI 未配置的任务不再重投，直接标记失败"
```

### Task 10: 语音 ASR/TTS 改为读库配置

**Files:**
- Modify: `.../modules/voiceinterview/service/QwenAsrService.java:55-95,118-124,217-290,653-691`
- Modify: `.../modules/voiceinterview/service/QwenTtsService.java:50-92,101-108,146-148,180-187,278-281,435-468`
- Modify: `.../modules/voiceinterview/config/VoiceInterviewProperties.java:136-167`（删 `qwen` 持有者与 `AsrConfig` / `QwenTtsConfig` 内部类）
- Test: `app/src/test/java/interview/guide/modules/voiceinterview/service/QwenAsrServiceTest.java:181`、`QwenTtsServiceTest.java:120`

**Interfaces:**
- Consumes: `LlmProviderRegistry.requireActive(ProviderKind.ASR|TTS)`、`AsrConfig` / `TtsConfig`（Task 2）
- Produces: `QwenAsrService` 与 `QwenTtsService` 无参构造改为注入 `LlmProviderRegistry`；删除 `reload(VoiceInterviewProperties)` 与全部配置 setter

- [ ] **Step 1: 先删掉启动硬失败**

`QwenAsrService.java:118-124` 与 `QwenTtsService.java:101-108` 各有一个 `@PostConstruct init()`，在 `apiKey` 为空时 `throw new IllegalStateException("API key must be configured before initializing QwenAsrService")`。这两处会让"不配 AI key 也能启动"直接落空，必须整段删除（含 `init()` 方法、`@PostConstruct` 注解与其上的 `@throws` 注释行）：

```bash
# 删除后确认没有残留调用
grep -rn "asrService.init()\|ttsService.init()" app/src
```

Expected: 无输出。

- [ ] **Step 2: QwenAsrService 改为按次解析**

删除字段 :55-73、构造器 :75-78、`reload` :79-83、`applyAsrConfig` :84-95、setter :653-691。加入：

```java
    private final LlmProviderRegistry llmProviderRegistry;

    public QwenAsrService(LlmProviderRegistry llmProviderRegistry) {
        this.llmProviderRegistry = llmProviderRegistry;
    }

    /** 每次建连时解析，用户在设置页改完立即生效，不需要重启或手动 reload。 */
    private ActiveAsr resolveActiveAsr() {
        LlmProviderRegistry.ResolvedConfig resolved = llmProviderRegistry.requireActive(ProviderKind.ASR);
        return new ActiveAsr(resolved.apiKey(), (AsrConfig) resolved.config());
    }

    private record ActiveAsr(String apiKey, AsrConfig config) {
    }
```

`startTranscriptionLocked`（:217 起）在方法开头解析一次，后续读取全部走局部变量。**解析必须写在 :227 的 `try {` 之外**——那里有个兜底 catch 会把异常转成 `onError` 回调，写在 try 内会让 7006 变成静默失败，Step 5 的测试也收不到异常：

```java
        ActiveAsr active = resolveActiveAsr();
        AsrConfig asr = active.config();

        try {
            OmniRealtimeParam param = OmniRealtimeParam.builder()
                    .model(asr.model())
                    .url(asr.url())
                    .apikey(active.apiKey())
                    .build();
```

以及 :279-288：

```java
                    transcriptionParam.setLanguage(asr.language());
                    transcriptionParam.setInputSampleRate(asr.sampleRate());
                    transcriptionParam.setInputAudioFormat(asr.format());

                    OmniRealtimeConfig config = OmniRealtimeConfig.builder()
                            .modalities(Collections.singletonList(OmniRealtimeModality.TEXT))
                            .enableTurnDetection(asr.enableTurnDetection())
                            .turnDetectionType(asr.turnDetectionType())
                            .turnDetectionThreshold(asr.turnDetectionThreshold())
                            .turnDetectionSilenceDurationMs(asr.turnDetectionSilenceDurationMs())
                            .transcriptionConfig(transcriptionParam)
                            .build();
```

补 import：`interview.guide.common.ai.LlmProviderRegistry`、`interview.guide.modules.llmprovider.model.AsrConfig`、`interview.guide.modules.llmprovider.model.ProviderKind`。

- [ ] **Step 3: QwenTtsService 同样处理**

删除字段 :50-66、:68（`connectTimeoutSeconds` 保留，见下）、构造器 :70-72、`reload` :74-78、`applyTtsConfig` :80-92、setter :435-468。

`connectTimeoutSeconds` 来自 `voice-interview.tts-connect-timeout-seconds`，属于运行时调优而非"选哪个模型"，**保留**，改为直接读 properties：

```java
    private final LlmProviderRegistry llmProviderRegistry;
    private final VoiceInterviewProperties voiceInterviewProperties;
    private final int connectTimeoutSeconds;

    public QwenTtsService(LlmProviderRegistry llmProviderRegistry,
                          VoiceInterviewProperties voiceInterviewProperties) {
        this.llmProviderRegistry = llmProviderRegistry;
        this.voiceInterviewProperties = voiceInterviewProperties;
        this.connectTimeoutSeconds = Math.max(1, voiceInterviewProperties.getTtsConnectTimeoutSeconds());
    }

    private ActiveTts resolveActiveTts() {
        LlmProviderRegistry.ResolvedConfig resolved = llmProviderRegistry.requireActive(ProviderKind.TTS);
        return new ActiveTts(resolved.apiKey(), (TtsConfig) resolved.config());
    }

    private record ActiveTts(String apiKey, TtsConfig config) {
    }
```

建连处 :146-148 与配置处 :180-187 改为：

```java
                    .model(tts.model())
                    .apikey(active.apiKey())
                    ...
                        .voice(tts.voice())
                        .mode(tts.mode())
                        .languageType(tts.languageType())
                        .speechRate(tts.speechRate())
                        .volume(tts.volume())
```

`format` / `sampleRate` 若在原文件的 :182 附近，同样从 `tts` 取。方法开头 `ActiveTts active = resolveActiveTts(); TtsConfig tts = active.config();`。

- [ ] **Step 4: 精简 VoiceInterviewProperties**

删除 `private QwenHolder qwen = new QwenHolder();`（:136 所在字段）、`QwenHolder` 内部类、`AsrConfig`（:141-154）、`QwenTtsConfig`（:155-167）。保留 `ttsConnectTimeoutSeconds`、`userUtteranceDebounceMs`、`minSilenceBeforeCommitMs`、`minCommitChars`、`maxWaitForContinuationMs`、`aiQuestionMaxChars`、`chunkedAudioEnabled`、`openingAudioWarmupEnabled`、`maxConcurrentTtsPerSession`、rate-limit、audio、context-compression、phase 各段。

先确认没有别处仍在读：

```bash
grep -rn "getQwen()" app/src/main/java app/src/test/java
```

Expected: 删完两/三个 service 后无输出。

`voice-interview.tts.default-voice`（application.yml:270-271）本任务不动——它对应的是另一个类，与 `qwen.tts` 无关。

- [ ] **Step 5: 修两个语音测试**

`QwenAsrServiceTest.java:181` 与 `QwenTtsServiceTest.java:120` 原本靠 setter / `reload(...)` 灌配置，改为 stub registry。以 ASR 为例：

```java
    private QwenAsrService buildService(String apiKey) {
        LlmProviderRegistry registry = mock(LlmProviderRegistry.class);
        when(registry.requireActive(ProviderKind.ASR)).thenReturn(
            new LlmProviderRegistry.ResolvedConfig(1L, ProviderCode.DASHSCOPE, "百炼语音",
                "wss://dashscope.aliyuncs.com/api-ws/v1/realtime", apiKey,
                new AsrConfig("wss://dashscope.aliyuncs.com/api-ws/v1/realtime",
                    "qwen3-asr-flash-realtime", "zh", "pcm", 16000,
                    true, "server_vad", 0.0f, 2000),
                LocalDateTime.now()));
        return new QwenAsrService(registry);
    }
```

新增一条断言型测试，锁住"未配置 ASR 时建会话抛 7006，而不是静默连不上"：

```java
    @Test
    @DisplayName("未配置语音识别时建转写会话直接抛 7006")
    void throwsWhenAsrNotConfigured() {
        LlmProviderRegistry registry = mock(LlmProviderRegistry.class);
        when(registry.requireActive(ProviderKind.ASR)).thenThrow(
            new BusinessException(ErrorCode.AI_NOT_CONFIGURED, "尚未配置语音识别服务，请先在设置页完成配置"));
        QwenAsrService service = new QwenAsrService(registry);

        assertThatThrownBy(() -> service.startTranscription("s1", x -> {}, x -> {}))
            .isInstanceOf(BusinessException.class)
            .hasFieldOrPropertyWithValue("code", ErrorCode.AI_NOT_CONFIGURED.getCode());
    }
```

测试类新建为 `QwenAsrConfigResolveTest.java`（与既有 `QwenAsrServiceTest` 分开，避免把 WebSocket 建连的既有测试一起搅乱）。

- [ ] **Step 6: 编译并跑测试**

Run: `./gradlew :app:compileJava --no-daemon && ./gradlew :app:test --tests "interview.guide.modules.voiceinterview.*" --no-daemon`
Expected: 编译通过；`voiceinterview` 包测试绿（3 个 `@Disabled` 类除外）。

- [ ] **Step 7: 提交**

```bash
git add -A app/src
git commit -m "feat(voice): 语音 ASR/TTS 配置改由数据库接入点提供

去掉两个服务的 @PostConstruct apiKey 硬校验，未配置改为调用时 7006。"
```

### Task 11: 配置文件与部署收尾

**Files:**
- Modify: `app/src/main/resources/application.yml:270-299`（删 `qwen.asr` / `qwen.tts` 模型段，保留 `tts.default-voice`）、`:103-132`（删 `providers.lmstudio/kimi/deepseek/glm`）、`:91-92` 注释、`:281-282`/`:295` 附近引用
- Modify: `application-dev.yml`、`application-test.yml`、`application-pre.yml`、`application-prod.yml`（删 `app.ai.*` 的 provider 与 default 段）
- Modify: `docker-compose.server.yml:29-30,42-43`
- Modify: `README.md:530-540`
- Modify: `.env.example`、`.env.lan.example`（删已作废的 AI 变量说明）

**Interfaces:**
- Consumes: Task 6（`LlmProviderProperties` 已裁剪）、Task 10（`qwen.*` 属性类已删）
- Produces: 启动仅需 `APP_AI_CONFIG_ENCRYPTION_KEY` + 数据库/Redis/存储连接；yaml 里不再出现任何模型选择项

- [ ] **Step 1: 删 base application.yml 的 provider 与模型段**

`app.ai` 段删除 `providers:` 整块（含 `lmstudio` :106-110、`kimi` :113-118、`deepseek` :120-124、`glm` :126-132）与 :91-92 的注释；保留 `security`、`advisors`、`structured-*`、`rag`、`agent-utils`。把 :91-92 的注释替换为：

```yaml
  ai:
    # 用哪家模型全部在设置页配置，落 llm_provider_config + llm_active_binding，
    # 这里不再放 provider / default-provider / embedding-model。
    security:
```

`voice-interview` 段删除 `qwen.asr`（:274-286）与 `qwen.tts`（:288-299）整块。**这两行必须一起删**：

```yaml
        api-key: ${app.ai.providers.dashscope.api-key}   # :278 与 :292
```

若只删 providers 段而留下这两处链式引用，属性解析失败会让应用起不来——这是本任务最容易漏的地方。删完后 `qwen:` 空壳也一并删除。

- [ ] **Step 2: 校验没有残留引用**

```bash
grep -rn "app.ai.providers\|app\.ai\.default-\|AI_BAILIAN_API_KEY\|AI_EMBEDDING_MODEL\|PROVIDER_LMSTUDIO\|PROVIDER_KIMI\|PROVIDER_DEEPSEEK\|PROVIDER_GLM" app/src frontend/src docker-compose*.yml .env*.example
```

Expected: 只剩 `README.md` 里待更新的说明（Step 4 处理）。出现 `app/src/main/java` 命中说明 Task 6 的 `LlmProviderProperties` 裁剪没做干净。

- [ ] **Step 3: 清理四个 profile 与 compose**

`application-dev.yml` / `application-test.yml`：删除 `app.ai.default-provider`、`default-embedding-provider`、`embedding-dimensions`、`providers:` 整块；保留 `app.ai.security.api-key-encryption-key`（dev/test 是明文，已 gitignore）。PG / Redis / RustFS / CORS 段不动。

`application-pre.yml:43-60` / `application-prod.yml` 同段删除；`APP_AI_CONFIG_ENCRYPTION_KEY` 保留。

`docker-compose.server.yml` 删除：

```yaml
    volumes:
      - app_llm_config:/root/.interview-guide
```

以及顶层

```yaml
volumes:
  app_llm_config:
```

并把文件头注释里"换环境只改 SPRING_PROFILES_ACTIVE"下面的 `test -> ...（当前用这个）` 说明补一句：AI 模型配置不再来自 yaml，改在设置页维护，落数据库。

- [ ] **Step 4: 修 README 里与代码不符的描述**

`README.md:530-540` 现称"运行时 provider 配置写入 `~/.interview-guide/llm-providers.yml` 与 `.env`，Docker 部署建议挂载卷"。代码里没有任何读回路径，该说法是错的。改为：

```markdown
### AI 模型配置

启动只要求 `APP_AI_CONFIG_ENCRYPTION_KEY`（用于加密页面上填写的 API Key，
定下后不可更换，否则已保存的 Key 全部解不开）。

模型接入点在**设置页**维护，落 `llm_provider_config` 表：
对话 / 向量 / 语音识别 / 语音合成四类各自可以建多份，同一类型只有一份生效。
未配置某一类时，用到它的功能会提示"尚未配置 XX 服务"。

注意：`APP_AI_CONFIG_ENCRYPTION_KEY` 变更后库里的密文全部作废，
必须重新在页面填写所有 API Key。
```

- [ ] **Step 5: 编译并跑全量后端测试**

Run: `./gradlew :app:test --no-daemon`
Expected: 全绿（除 `@Disabled` 类与需要真实 Redis 的限流测试，后者按 Task 7 Step 5 的说明记录）。

- [ ] **Step 6: 提交**

```bash
git add app/src/main/resources/application.yml app/src/main/resources/application-pre.yml \
        app/src/main/resources/application-prod.yml docker-compose.server.yml README.md .env.example
git commit -m "refactor(config): AI 模型选择项从 yaml 移出

provider 播种取消后这些配置已无读取方；链式的语音 api-key 引用一并删除。"
```

（`application-dev.yml` / `application-test.yml` 在 `.gitignore` 内，不入库；本地手改。）

---

## 阶段五：前端

### Task 12: ApiError 与全局 toast

**Files:**
- Modify: `frontend/src/api/request.ts:113-129`
- Create: `frontend/src/utils/toastBus.ts`
- Create: `frontend/src/components/Toast.tsx`
- Modify: `frontend/src/main.tsx`
- Test: `frontend/src/api/apiError.test.ts`

**Interfaces:**
- Consumes: `Result<T>` 信封 `{ code, message, data }`；后端 `AI_NOT_CONFIGURED = 7006`
- Produces: `class ApiError extends Error { code?: number }`；`toastBus.error(message, action?)` / `.success(message)` / `.info(message)` / `.subscribe(handler)`；`<ToastProvider />`

- [ ] **Step 1: 写失败的测试**

前端已有 `node --test src/**.test.ts` 惯例（`package.json` 的 `test:batch-upload` 等），沿用：

```ts
import test from 'node:test';
import assert from 'node:assert/strict';
import { ApiError, isNotConfigured } from './apiError';
import { toastBus, type ToastPayload } from '../utils/toastBus';

test('ApiError 保留后端 code，message 不变', () => {
  const error = new ApiError('尚未配置向量服务，请先在设置页完成配置', 7006);
  assert.equal(error.code, 7006);
  assert.equal(error.message, '尚未配置向量服务，请先在设置页完成配置');
  assert.ok(error instanceof Error);
});

test('isNotConfigured 只认 7006', () => {
  assert.equal(isNotConfigured(new ApiError('x', 7006)), true);
  assert.equal(isNotConfigured(new ApiError('x', 7001)), false);
  assert.equal(isNotConfigured(new Error('x')), false);
});

test('toastBus 把 error 事件推给订阅者，并在退订后停止推送', () => {
  const seen: ToastPayload[] = [];
  const unsubscribe = toastBus.subscribe((payload) => seen.push(payload));

  toastBus.error('尚未配置对话服务', { label: '去设置', to: '/settings?kind=chat' });
  assert.equal(seen.length, 1);
  assert.equal(seen[0].tone, 'error');
  assert.equal(seen[0].action?.to, '/settings?kind=chat');

  unsubscribe();
  toastBus.error('不会再送达');
  assert.equal(seen.length, 1);
});

test('去设置链接按 kind 生成锚点', () => {
  toastBus.subscribe(() => {});
  const payloads: ToastPayload[] = [];
  const off = toastBus.subscribe((payload) => payloads.push(payload));
  toastBus.notConfigured('EMBEDDING');
  assert.match(payloads.at(-1)!.action!.to, /kind=embedding$/);
  off();
});
```

`package.json` 增加脚本：

```json
    "test:api-error": "node --test src/api/apiError.test.ts",
```

- [ ] **Step 2: 运行测试确认失败**

Run: `cd frontend && node --test src/api/apiError.test.ts`
Expected: FAIL，`Cannot find module './apiError'`。

- [ ] **Step 3: 写 ApiError**

`frontend/src/api/apiError.ts`：

```ts
export class ApiError extends Error {
  readonly code?: number;

  constructor(message: string, code?: number) {
    super(message);
    this.name = 'ApiError';
    this.code = code;
  }
}

export const AI_NOT_CONFIGURED = 7006;

export function isNotConfigured(error: unknown): error is ApiError {
  return error instanceof ApiError && error.code === AI_NOT_CONFIGURED;
}
```

- [ ] **Step 4: 写 toastBus**

`frontend/src/utils/toastBus.ts`：

```ts
export interface ToastAction {
  label: string;
  to: string;
}

export interface ToastPayload {
  message: string;
  tone: 'error' | 'success' | 'info';
  action?: ToastAction;
}

type Handler = (payload: ToastPayload) => void;

const handlers = new Set<Handler>();

function emit(payload: ToastPayload) {
  handlers.forEach((handler) => handler(payload));
}

export const toastBus = {
  subscribe(handler: Handler): () => void {
    handlers.add(handler);
    return () => handlers.delete(handler);
  },
  error(message: string, action?: ToastAction) {
    emit({ message, tone: 'error', action });
  },
  success(message: string) {
    emit({ message, tone: 'success' });
  },
  info(message: string) {
    emit({ message, tone: 'info' });
  },
  /** kind 是后端枚举名，锚点用小写查询参数，与 routes 常量保持一致。 */
  notConfigured(kind: string, message?: string) {
    emit({
      message: message ?? `尚未配置${kindLabel(kind)}服务，请先在设置页完成配置`,
      tone: 'error',
      action: { label: '去设置', to: `/settings?kind=${kind.toLowerCase()}` },
    });
  },
};

function kindLabel(kind: string): string {
  switch (kind.toUpperCase()) {
    case 'CHAT':
      return '对话';
    case 'EMBEDDING':
      return '向量';
    case 'ASR':
      return '语音识别';
    case 'TTS':
      return '语音合成';
    default:
      return kind;
  }
}
```

- [ ] **Step 5: 让拦截器保留 code 并在 7006 时冒泡 toast**

`request.ts` 里 `code !== 200` 的分支（约 :126）当前是：

```ts
      return Promise.reject(new Error(result.message));
```

替换为：

```ts
      const error = new ApiError(result.message, result.code);
      if (isNotConfigured(error)) {
        // 未配置属于"必须去设置页"的错误，统一在这里冒泡，
        // 页面不必各自 try/catch 再拼一遍提示。
        toastBus.error(error.message, { label: '去设置', to: '/settings?kind=chat' });
      }
      return Promise.reject(error);
```

补 import：

```ts
import { ApiError, isNotConfigured } from './apiError';
import { toastBus } from '../utils/toastBus';
```

`kind=chat` 在这里是兜底：拦截器拿不到"这次调用需要哪个 kind"。真正精确的锚点由调用方决定——`uploadKnowledgeBase` 等函数在自己的 catch 里调 `toastBus.notConfigured('EMBEDDING', message)` 覆盖；为避免双重弹窗，页面层只在确实需要精确跳转时覆盖，兜底这条只在 `data.kind` 未知时生效。更简单的做法是直接不写死，改为读取请求配置：

```ts
      if (isNotConfigured(error)) {
        const kind = (config.headers?.get?.('X-AI-Kind') as string) ?? 'chat';
        toastBus.notConfigured(kind, error.message);
      }
```

采用后者：`api/` 里每个会命中 AI 的请求在 axios config 上带 `headers: { 'X-AI-Kind': 'EMBEDDING' }`，提示文案与跳转锚点都精确，且不需要页面写任何 catch 逻辑。Task 13 里逐个补 header。

- [ ] **Step 6: 写 Toast 组件并挂载**

`frontend/src/components/Toast.tsx`：

```tsx
import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { AlertCircle, CheckCircle2, Info, X } from 'lucide-react';
import { toastBus, type ToastPayload } from '../utils/toastBus';

const ICONS = { error: AlertCircle, success: CheckCircle2, info: Info } as const;
const TONE_CLASSES = {
  error: 'border-red-200 bg-red-50 text-red-800',
  success: 'border-emerald-200 bg-emerald-50 text-emerald-800',
  info: 'border-sky-200 bg-sky-50 text-sky-800',
} as const;

export default function ToastHost() {
  const [toasts, setToasts] = useState<(ToastPayload & { id: number })[]>([]);
  const navigate = useNavigate();

  useEffect(() => {
    let nextId = 0;
    return toastBus.subscribe((payload) => {
      const id = nextId++;
      setToasts((current) => [...current, { ...payload, id }]);
      setTimeout(() => setToasts((current) => current.filter((item) => item.id !== id)), 5000);
    });
  }, []);

  if (toasts.length === 0) return null;

  return (
    <div className="fixed top-4 right-4 z-[100] flex flex-col gap-2">
      {toasts.map((toast) => {
        const Icon = ICONS[toast.tone];
        return (
          <div
            key={toast.id}
            className={`flex items-start gap-2 rounded-lg border px-4 py-3 text-sm shadow-lg ${TONE_CLASSES[toast.tone]}`}
          >
            <Icon className="mt-0.5 h-4 w-4 shrink-0" />
            <span className="max-w-xs">{toast.message}</span>
            {toast.action && (
              <button
                type="button"
                className="ml-1 shrink-0 underline text-sm"
                onClick={() => navigate(toast.action!.to)}
              >
                {toast.action.label}
              </button>
            )}
            <button
              type="button"
              aria-label="关闭提示"
              onClick={() => setToasts((current) => current.filter((item) => item.id !== toast.id))}
            >
              <X className="h-4 w-4 opacity-60" />
            </button>
          </div>
        );
      })}
    </div>
  );
}
```

`main.tsx` 挂载（在 `BrowserRouter` 内层，`useNavigate` 才可用）：

```tsx
import ToastHost from './components/Toast';
...
      <BrowserRouter>
        <App />
        <ToastHost />
      </BrowserRouter>
```

- [ ] **Step 7: 跑测试与构建**

Run: `cd frontend && node --test src/api/apiError.test.ts && pnpm run build`
Expected: 测试 PASS（4 个），`tsc && vite build` 成功。

- [ ] **Step 8: 提交**

```bash
git add frontend/src/api frontend/src/utils/toastBus.ts frontend/src/components/Toast.tsx \
        frontend/src/main.tsx frontend/package.json
git commit -m "feat(frontend): 错误码透传与全局 toast，未配置 AI 时引导去设置"
```

### Task 13: 类型、API 客户端与状态预检

**Files:**
- Rewrite: `frontend/src/types/llmProvider.ts`
- Rewrite: `frontend/src/api/llmProvider.ts`
- Create: `frontend/src/pages/aiStatus.ts`
- Create: `frontend/src/hooks/useAiStatus.ts`
- Modify: `frontend/src/constants/routes.ts`
- Test: `frontend/src/pages/aiStatus.test.ts`

**Interfaces:**
- Consumes: Task 6 的 `/api/llm-provider/configs|active|status|catalog`
- Produces:
  - `type ProviderKind = 'CHAT' | 'EMBEDDING' | 'ASR' | 'TTS'`
  - `interface ProviderItem { id: number; kind: ProviderKind; provider: string; name: string; baseUrl: string; maskedApiKey: string | null; active: boolean; config: Record<string, unknown> }`
  - `interface KindStatus { configured: boolean; provider?: string; name?: string; model?: string }`、`interface AiStatus { chat: KindStatus; embedding: KindStatus; asr: KindStatus; tts: KindStatus }`
  - `interface VendorTemplate { code: string; label: string; defaultBaseUrl: string; requiresApiKey: boolean; supportedKinds: ProviderKind[]; defaultModels: Partial<Record<ProviderKind, string>> }`
  - `aiStatus.ts`：`missingKinds(status, needs): ProviderKind[]`、`bannerText(missing, status): string | null`、`KIND_LABELS`
  - `useAiStatus(): { status: AiStatus | null; refresh: () => Promise<void> }`

- [ ] **Step 1: 写失败的测试**

```ts
import test from 'node:test';
import assert from 'node:assert/strict';
import { bannerText, missingKinds } from './aiStatus';
import type { AiStatus } from '../types/llmProvider';

const ready: AiStatus = {
  chat: { configured: true, provider: 'DASHSCOPE', name: '百炼对话', model: 'qwen4-max' },
  embedding: { configured: true, provider: 'DASHSCOPE', name: '百炼向量', model: 'text-embedding-v3' },
  asr: { configured: true, provider: 'DASHSCOPE', name: '百炼语音识别', model: 'qwen3-asr-flash-realtime' },
  tts: { configured: true, provider: 'DASHSCOPE', name: '百炼语音合成', model: 'qwen3-tts-flash-realtime' },
};

test('全部就绪时没有缺失项', () => {
  assert.deepEqual(missingKinds(ready, ['CHAT', 'EMBEDDING']), []);
});

test('按调用所需列出缺失的服务', () => {
  const status = { ...ready, embedding: { configured: false } };
  assert.deepEqual(missingKinds(status, ['CHAT', 'EMBEDDING']), ['EMBEDDING']);
});

test('横幅文案带出缺失服务名', () => {
  const status = { ...ready, embedding: { configured: false } };
  assert.equal(bannerText(missingKinds(status, ['CHAT', 'EMBEDDING']), status),
    '向量服务尚未配置，上传的文档无法向量化，请先完成配置');
});

test('多个缺失时合并成一句', () => {
  const status = { ...ready, asr: { configured: false }, tts: { configured: false } };
  assert.match(bannerText(missingKinds(status, ['CHAT', 'ASR', 'TTS']), status) ?? '',
    /语音识别、语音合成/);
});

test('全部就绪时不显示横幅', () => {
  assert.equal(bannerText([], ready), null);
});
```

`package.json` 增加：`"test:ai-status": "node --test src/pages/aiStatus.test.ts",`

- [ ] **Step 2: 运行测试确认失败**

Run: `cd frontend && node --test src/pages/aiStatus.test.ts`
Expected: FAIL，找不到 `./aiStatus`。

- [ ] **Step 3: 写纯函数**

`frontend/src/pages/aiStatus.ts`：

```ts
import type { AiStatus, KindStatus, ProviderKind } from '../types/llmProvider';

export const KIND_LABELS: Record<ProviderKind, string> = {
  CHAT: '对话',
  EMBEDDING: '向量',
  ASR: '语音识别',
  TTS: '语音合成',
};

const ACTIONS: Record<ProviderKind, string> = {
  CHAT: '简历分析与出题无法进行',
  EMBEDDING: '知识库向量化无法进行',
  ASR: '语音面试无法收音',
  TTS: '语音面试无法播报',
};

export function missingKinds(status: AiStatus, needs: ProviderKind[]): ProviderKind[] {
  return needs.filter((kind) => !toKindStatus(status, kind)?.configured);
}

function toKindStatus(status: AiStatus, kind: ProviderKind): KindStatus | undefined {
  switch (kind) {
    case 'CHAT':
      return status.chat;
    case 'EMBEDDING':
      return status.embedding;
    case 'ASR':
      return status.asr;
    case 'TTS':
      return status.tts;
  }
}

export function bannerText(missing: ProviderKind[], status: AiStatus): string | null {
  if (missing.length === 0) return null;
  const names = missing.map((kind) => KIND_LABELS[kind]).join('、');
  const effect = ACTIONS[missing[0]];
  return `${names}服务尚未配置，${effect}，请先完成配置`;
}

export function activeName(status: AiStatus, kind: ProviderKind): string | null {
  const entry = toKindStatus(status, kind);
  return entry?.configured ? `${entry.name} · ${entry.model}` : null;
}
```

- [ ] **Step 4: 重写类型与 API 客户端**

`frontend/src/types/llmProvider.ts` 全文替换（旧的 `ProviderItem.id: string`、`DefaultProvider`、`AsrConfig` / `TtsConfig` 请求响应类型全部作废）：

```ts
export type ProviderKind = 'CHAT' | 'EMBEDDING' | 'ASR' | 'TTS';

export interface ChatConfig {
  model: string;
  temperature?: number;
}

export interface EmbeddingConfig {
  model: string;
  dimensions: number;
}

export interface AsrConfig {
  url: string;
  model: string;
  language: string;
  format: string;
  sampleRate: number;
  enableTurnDetection: boolean;
  turnDetectionType: string;
  turnDetectionThreshold: number;
  turnDetectionSilenceDurationMs: number;
}

export interface TtsConfig {
  model: string;
  voice: string;
  format: string;
  sampleRate: number;
  mode: string;
  languageType: string;
  speechRate: number;
  volume: number;
}

export type AnyKindConfig = ChatConfig | EmbeddingConfig | AsrConfig | TtsConfig;

export interface ProviderItem {
  id: number;
  kind: ProviderKind;
  provider: string;
  name: string;
  baseUrl: string;
  maskedApiKey: string | null;
  active: boolean;
  config: Record<string, unknown>;
}

export interface SaveProviderRequest {
  kind: ProviderKind;
  provider: string;
  name: string;
  baseUrl: string;
  apiKey?: string;
  config: Record<string, unknown>;
}

export interface UpdateProviderRequest extends Partial<Omit<SaveProviderRequest, 'kind' | 'provider'>> {}

export interface ActivateRequest {
  kind: ProviderKind;
  id: number | null;
}

export interface ProviderTestResult {
  success: boolean;
  message: string;
  model: string;
}

export interface KindStatus {
  configured: boolean;
  provider?: string;
  name?: string;
  model?: string;
}

export interface AiStatus {
  chat: KindStatus;
  embedding: KindStatus;
  asr: KindStatus;
  tts: KindStatus;
}

export interface VendorTemplate {
  code: string;
  label: string;
  defaultBaseUrl: string;
  requiresApiKey: boolean;
  supportedKinds: ProviderKind[];
  defaultModels: Partial<Record<ProviderKind, string>>;
}
```

`frontend/src/api/llmProvider.ts` 全文替换（路径与 `X-AI-Kind` 头按 Task 12 Step 5 的约定）：

```ts
import request from './request';
import type {
  ActivateRequest,
  AiStatus,
  ProviderItem,
  ProviderKind,
  ProviderTestResult,
  SaveProviderRequest,
  UpdateProviderRequest,
  VendorTemplate,
} from '../types/llmProvider';

/** 让拦截器知道这次调用依赖哪个模型类型，未配置时提示能跳到正确的设置锚点。 */
function kindHeader(kind: ProviderKind) {
  return { headers: { 'X-AI-Kind': kind } };
}

export const listProviderConfigs = (kind?: ProviderKind) =>
  request.get<ProviderItem[]>('/llm-provider/configs', { params: kind ? { kind } : {} }).then((r) => r.data);

export const getProviderConfig = (id: number) =>
  request.get<ProviderItem>(`/llm-provider/configs/${id}`).then((r) => r.data);

export const createProviderConfig = (payload: SaveProviderRequest) =>
  request.post<number>('/llm-provider/configs', payload, kindHeader(payload.kind)).then((r) => r.data);

export const updateProviderConfig = (id: number, payload: UpdateProviderRequest, kind: ProviderKind) =>
  request.put<void>(`/llm-provider/configs/${id}`, payload, kindHeader(kind)).then((r) => r.data);

export const deleteProviderConfig = (id: number) =>
  request.delete<void>(`/llm-provider/configs/${id}`).then((r) => r.data);

export const activateProvider = (payload: ActivateRequest) =>
  request.put<void>('/llm-provider/active', payload, kindHeader(payload.kind ?? 'CHAT')).then((r) => r.data);

export const testProviderConfig = (id: number, kind: ProviderKind) =>
  request.post<ProviderTestResult>(`/llm-provider/configs/${id}/test`, null, kindHeader(kind)).then((r) => r.data);

export const fetchAiStatus = () =>
  request.get<AiStatus>('/llm-provider/status').then((r) => r.data);

export const fetchVendorCatalog = () =>
  request.get<VendorTemplate[]>('/llm-provider/catalog').then((r) => r.data);
```

`X-AI-Kind` 是自定义请求头，浏览器会先发 OPTIONS 预检——确认后端 CORS 允许的 header 列表包含它：

```bash
grep -rn "allowedHeaders\|setAllowedHeaders" app/src/main/java
```

若存在显式白名单且不含 `X-AI-Kind`，把它加进去；若是 `*` 则无需改动。

- [ ] **Step 5: 路由常量与 hook**

`constants/routes.ts` 的 `ROUTES` 补两项（当前 `/settings` 只写死在 `App.tsx:245`）：

```ts
  settings: '/settings',
  settingsFor: (kind: string) => `/settings?kind=${kind.toLowerCase()}`,
```

补完后把 `utils/toastBus.ts` 里写死的 `to: '/settings?kind=' + kind.toLowerCase()` 换成 `ROUTES.settingsFor(kind)`，避免同一个路径两处定义。

`frontend/src/hooks/useAiStatus.ts`：

```ts
import { createContext, useCallback, useContext, useEffect, useState } from 'react';
import { fetchAiStatus } from '../api/llmProvider';
import type { AiStatus } from '../types/llmProvider';

interface AiStatusValue {
  status: AiStatus | null;
  refresh: () => Promise<void>;
}

export const AiStatusContext = createContext<AiStatusValue>({ status: null, refresh: async () => {} });

export function useAiStatusProvider(): AiStatusValue {
  const [status, setStatus] = useState<AiStatus | null>(null);

  const refresh = useCallback(async () => {
    try {
      setStatus(await fetchAiStatus());
    } catch {
      // 状态接口失败不应打扰用户，页面自身的调用仍会得到后端校验
    }
  }, []);

  useEffect(() => {
    refresh();
  }, [refresh]);

  return { status, refresh };
}

export function useAiStatus(): AiStatusValue {
  return useContext(AiStatusContext);
}
```

- [ ] **Step 6: 跑测试与构建**

Run: `cd frontend && node --test src/pages/aiStatus.test.ts && pnpm run build`
Expected: 测试 PASS（5 个）；`tsc` 会报 `SettingsPage.tsx` 仍引用已删类型——那是 Task 14 的内容，此处允许红。先跑测试确认纯函数无误。

- [ ] **Step 7: 提交**

```bash
git add frontend/src/types/llmProvider.ts frontend/src/api/llmProvider.ts \
        frontend/src/pages/aiStatus.ts frontend/src/pages/aiStatus.test.ts \
        frontend/src/hooks/useAiStatus.ts frontend/src/constants/routes.ts frontend/package.json
git commit -m "feat(frontend): 接入点类型、API 客户端与状态预检 hook"
```

### Task 14: 设置页按类型分组

**Files:**
- Modify: `frontend/src/pages/SettingsPage.tsx`
- Create: `frontend/src/components/settings/ProviderGroup.tsx`
- Create: `frontend/src/components/settings/ProviderFormModal.tsx`
- Modify: `frontend/src/App.tsx:245`

**Interfaces:**
- Consumes: Task 13 的 `api/llmProvider` 全部函数与类型、`KIND_LABELS`
- Produces: `<ProviderGroup kind title items activeId onActivate onCreate onEdit onDelete onTest />`、`<ProviderFormModal kind template vendors ... />`；页面读取 `?kind=` 查询参数并定位到对应分组

- [ ] **Step 1: 拆分可复用组件**

`ProviderGroup.tsx`（一组 = 一个 kind 的列表 + 启用单选）：

```tsx
import { BadgeCheck, Pencil, PlugZapper, Trash2 } from 'lucide-react';
import type { ProviderItem, ProviderKind } from '../../types/llmProvider';
import { KIND_LABELS } from '../../pages/aiStatus';

interface Props {
  kind: ProviderKind;
  items: ProviderItem[];
  onActivate: (kind: ProviderKind, id: number | null) => void;
  onEdit: (item: ProviderItem) => void;
  onDelete: (item: ProviderItem) => void;
  onTest: (item: ProviderItem) => void;
}

export default function ProviderGroup({ kind, items, onActivate, onEdit, onDelete, onTest }: Props) {
  const activeId = items.find((item) => item.active)?.id ?? null;

  return (
    <section className="rounded-xl border border-slate-200 bg-white p-5">
      <header className="mb-4 flex items-center justify-between">
        <div>
          <h3 className="text-base font-semibold">{KIND_LABELS[kind]}服务</h3>
          <p className="text-xs text-slate-500">
            {activeId ? '已启用' : `未启用${KIND_LABELS[kind]}接入点，相关功能会提示未配置`}
          </p>
        </div>
        <span className="text-xs text-slate-400">{items.length} 个接入点</span>
      </header>

      {items.length === 0 ? (
        <p className="rounded-lg bg-slate-50 px-4 py-6 text-center text-sm text-slate-500">
          还没有{KIND_LABELS[kind]}接入点，先新建一个再启用。
        </p>
      ) : (
        <ul className="divide-y divide-slate-100">
          {items.map((item) => (
            <li key={item.id} className="flex items-center gap-3 py-3">
              <button
                type="button"
                aria-label={`启用 ${item.name}`}
                onClick={() => onActivate(kind, item.active ? null : item.id)}
                className={item.active ? 'text-emerald-600' : 'text-slate-300 hover:text-slate-400'}
              >
                <BadgeCheck className="h-5 w-5" />
              </button>
              <div className="min-w-0 flex-1">
                <p className="truncate text-sm font-medium">{item.name}</p>
                <p className="truncate text-xs text-slate-500">
                  {item.provider} · {String(item.config.model ?? '')} · {item.maskedApiKey ?? '无需 Key'}
                </p>
              </div>
              <button type="button" title="连通性测试" onClick={() => onTest(item)}>
                <PlugZapper className="h-4 w-4 text-slate-400" />
              </button>
              <button type="button" title="编辑" onClick={() => onEdit(item)}>
                <Pencil className="h-4 w-4 text-slate-400" />
              </button>
              <button type="button" title="删除" onClick={() => onDelete(item)}>
                <Trash2 className="h-4 w-4 text-red-400" />
              </button>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
```

- [ ] **Step 2: 写统一编辑弹窗**

`ProviderFormModal.tsx` 按 kind 渲染不同字段集，取代原来的通用表单 + 两个语音弹窗：

```tsx
import { useEffect, useState } from 'react';
import type { ProviderItem, ProviderKind, SaveProviderRequest, VendorTemplate } from '../../types/llmProvider';
import { KIND_LABELS } from '../../pages/aiStatus';

interface Props {
  kind: ProviderKind;
  vendors: VendorTemplate[];
  editing: ProviderItem | null;
  onSubmit: (payload: SaveProviderRequest, id: number | null) => Promise<void>;
  onClose: () => void;
}

const FIELDS: Record<ProviderKind, { key: string; label: string; type?: 'number' }[]> = {
  CHAT: [
    { key: 'model', label: '模型名' },
    { key: 'temperature', label: 'temperature', type: 'number' },
  ],
  EMBEDDING: [
    { key: 'model', label: '向量模型名' },
    { key: 'dimensions', label: '向量维度（固定 1024）', type: 'number' },
  ],
  ASR: [
    { key: 'url', label: 'WebSocket 地址' },
    { key: 'model', label: '模型名' },
    { key: 'language', label: '语言' },
    { key: 'format', label: '音频格式' },
    { key: 'sampleRate', label: '采样率', type: 'number' },
    { key: 'turnDetectionType', label: '断句类型' },
    { key: 'turnDetectionThreshold', label: '断句阈值', type: 'number' },
    { key: 'turnDetectionSilenceDurationMs', label: '静音判停(ms)', type: 'number' },
  ],
  TTS: [
    { key: 'model', label: '模型名' },
    { key: 'voice', label: '音色' },
    { key: 'format', label: '音频格式' },
    { key: 'sampleRate', label: '采样率', type: 'number' },
    { key: 'mode', label: '提交模式' },
    { key: 'languageType', label: '语言' },
    { key: 'speechRate', label: '语速', type: 'number' },
    { key: 'volume', label: '音量', type: 'number' },
  ],
};

export default function ProviderFormModal({ kind, vendors, editing, onSubmit, onClose }: Props) {
  const [provider, setProvider] = useState(editing?.provider ?? vendors[0]?.code ?? 'DASHSCOPE');
  const [name, setName] = useState(editing?.name ?? '');
  const [baseUrl, setBaseUrl] = useState(editing?.baseUrl ?? '');
  const [apiKey, setApiKey] = useState('');
  const [fields, setFields] = useState<Record<string, string>>(() => {
    const initial: Record<string, string> = {};
    FIELDS[kind].forEach(({ key }) => {
      initial[key] = editing ? String(editing.config[key] ?? '') : '';
    });
    return initial;
  });

  const template = vendors.find((vendor) => vendor.code === provider);

  // 换厂商时预填该厂商的默认地址与模型，用户已手工改过的地址不覆盖
  useEffect(() => {
    if (!template) return;
    setBaseUrl((current) => (editing ? current : current || template.defaultBaseUrl));
    setFields((current) => {
      const model = template.defaultModels?.[kind];
      return model && !current.model ? { ...current, model } : current;
    });
  }, [provider, kind, template, editing]);

  const submit = async () => {
    const config: Record<string, unknown> = {};
    FIELDS[kind].forEach(({ key, type }) => {
      const raw = fields[key]?.trim();
      if (!raw) return;
      config[key] = type === 'number' ? Number(raw) : raw;
    });
    await onSubmit(
      { kind, provider, name, baseUrl, apiKey: apiKey.trim() || undefined, config },
      editing?.id ?? null,
    );
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/30 p-4">
      <div className="w-full max-w-lg rounded-xl bg-white p-6 shadow-xl">
        <h2 className="mb-4 text-lg font-semibold">
          {editing ? '编辑' : '新建'}{KIND_LABELS[kind]}接入点
        </h2>

        <div className="space-y-3">
          <select
            className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
            value={provider}
            onChange={(event) => setProvider(event.target.value)}
          >
            {vendors
              .filter((vendor) => vendor.supportedKinds.includes(kind))
              .map((vendor) => (
                <option key={vendor.code} value={vendor.code}>{vendor.label}</option>
              ))}
          </select>

          <input className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
            placeholder="名称（同类型内唯一）" value={name} onChange={(e) => setName(e.target.value)} />
          <input className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
            placeholder="Base URL" value={baseUrl} onChange={(e) => setBaseUrl(e.target.value)} />
          <input className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
            type="password"
            placeholder={template?.requiresApiKey ? 'API Key' : 'API Key（本地推理可留空）'}
            value={apiKey} onChange={(e) => setApiKey(e.target.value)} />

          {FIELDS[kind].map(({ key, label, type }) => (
            <input key={key} className="w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
              placeholder={label} type={type ?? 'text'} value={fields[key]}
              onChange={(e) => setFields((current) => ({ ...current, [key]: e.target.value }))} />
          ))}

          {editing && (
            <p className="text-xs text-slate-500">留空 API Key 表示保留已保存的密钥。</p>
          )}
        </div>

        <div className="mt-5 flex justify-end gap-2">
          <button type="button" className="rounded-lg px-4 py-2 text-sm" onClick={onClose}>取消</button>
          <button type="button" className="rounded-lg bg-slate-900 px-4 py-2 text-sm text-white"
            onClick={submit}>保存</button>
        </div>
      </div>
    </div>
  );
}
```

- [ ] **Step 3: 改写页面骨架**

删除内容：`PROVIDER_PRESETS`（:16-80，改由 `/catalog` 提供）、`defaultProviderId` / `defaultEmbeddingProviderId` state（:142-143）、`asrConfig` / `ttsConfig` / `asrForm` / `ttsForm`（:188-197）、`handleSetDefault` / `handleConfirmSetDefault`（:403-426）、`handleSetEmbeddingDefault` / `handleConfirmSetEmbeddingDefault`（:428-460）、`openAsrModal` / `openTtsModal` / `handleSaveAsr` / `handleSaveTts` / `handleTestAsr`（:466-535）、Provider 卡片区（:572-734）、语音服务区（:736-866）、新建/编辑弹窗（:871-1188）、语音弹窗（:1190-1379）、两个"设为默认" ConfirmDialog（:1381-1409）、页面内 toast（:1476-1497，改用 `toastBus`）。

保留：删除确认对话框（:1411-1474）、页面 header 与整体 motion 包装（:545、:566）。

新骨架：

```tsx
export default function SettingsPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const { refresh } = useAiStatus();
  const [configs, setConfigs] = useState<ProviderItem[]>([]);
  const [vendors, setVendors] = useState<VendorTemplate[]>([]);
  const [modal, setModal] = useState<{ kind: ProviderKind; editing: ProviderItem | null } | null>(null);
  const [pendingDelete, setPendingDelete] = useState<ProviderItem | null>(null);

  const focusKind = (searchParams.get('kind') ?? 'chat').toUpperCase() as ProviderKind;

  const loadData = useCallback(async () => {
    const [configList, catalog] = await Promise.all([listProviderConfigs(), fetchVendorCatalog()]);
    setConfigs(configList);
    setVendors(catalog);
  }, []);

  useEffect(() => { loadData(); }, [loadData]);

  const handleActivate = async (kind: ProviderKind, id: number | null) => {
    await activateProvider({ kind, id });
    await Promise.all([loadData(), refresh()]);
    toastBus.success(id ? `${KIND_LABELS[kind]}服务已启用` : `已停用${KIND_LABELS[kind]}服务`);
  };

  const handleSubmit = async (payload: SaveProviderRequest, id: number | null) => {
    try {
      if (id) {
        await updateProviderConfig(id, { name: payload.name, baseUrl: payload.baseUrl,
          apiKey: payload.apiKey, config: payload.config }, payload.kind);
      } else {
        await createProviderConfig(payload);
      }
      setModal(null);
      await Promise.all([loadData(), refresh()]);
      toastBus.success('已保存');
    } catch (error) {
      toastBus.error(error instanceof Error ? error.message : '保存失败');
    }
  };

  const handleTest = async (item: ProviderItem) => {
    const result = await testProviderConfig(item.id, item.kind);
    if (result.success) {
      toastBus.success(result.message);
    } else {
      toastBus.error(result.message);
    }
  };

  return (
    <div className="mx-auto max-w-3xl space-y-6 p-6">
      <header>
        <h1 className="text-xl font-semibold">AI 服务设置</h1>
        <p className="mt-1 text-sm text-slate-500">
          四类模型各自可配置多个接入点，同一时间只启用一个；未配置的类别在相关功能里会提示先去设置。
        </p>
      </header>

      {(['CHAT', 'EMBEDDING', 'ASR', 'TTS'] as ProviderKind[]).map((kind) => (
        <div key={kind} id={`group-${kind.toLowerCase()}`}
          className={kind === focusKind ? 'ring-2 ring-blue-400 ring-offset-2 rounded-xl' : ''}>
          <ProviderGroup
            kind={kind}
            items={configs.filter((item) => item.kind === kind)}
            onActivate={handleActivate}
            onEdit={(item) => setModal({ kind, editing: item })}
            onDelete={setPendingDelete}
            onTest={handleTest}
          />
          <button type="button" className="mt-2 text-sm text-blue-600"
            onClick={() => setModal({ kind, editing: null })}>
            + 新建{KIND_LABELS[kind]}接入点
          </button>
        </div>
      ))}

      {modal && (
        <ProviderFormModal
          kind={modal.kind}
          vendors={vendors}
          editing={modal.editing}
          onSubmit={handleSubmit}
          onClose={() => setModal(null)}
        />
      )}
      ...删除确认框...
    </div>
  );
}
```

`onEdit={(item) => setModal({ kind, editing: item })}` 里的 `kind` 用 map 参数的 `kind`，不要用 `item.kind`（两者必然相同，但写成前者可避免读者误以为能跨类型编辑）。

- [ ] **Step 4: 进入页面时按 `?kind=` 滚动定位**

toast 的"去设置"带 `?kind=embedding`，进页面后要滚到对应分组：

```tsx
  useEffect(() => {
    if (!focusKind) return;
    document.getElementById(`group-${focusKind.toLowerCase()}`)
      ?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }, [focusKind, configs.length]);
```

`App.tsx:245` 的路由保持 `settings` 不变（`?kind=` 是查询参数，不需要新路由）。

- [ ] **Step 5: 类型检查与构建**

Run: `cd frontend && pnpm run build`
Expected: 成功。若 `tsc` 报 `ProviderItem` 上不存在 `defaultChatProvider` 等旧字段，说明还有页面残留（`grep -rn "defaultChatProvider\|supportsEmbedding\|embeddingModel" frontend/src` 清零）。

- [ ] **Step 6: 提交**

```bash
git add frontend/src/pages/SettingsPage.tsx frontend/src/components/settings
git commit -m "feat(frontend): 设置页按模型类型分组并统一编辑表单"
```

### Task 15: 入口页横幅与 e2e

**Files:**
- Create: `frontend/src/components/AiStatusBanner.tsx`
- Modify: `frontend/src/components/Layout.tsx:241`
- Modify: `frontend/src/pages/UploadPage.tsx`、`frontend/src/pages/KnowledgeBaseUploadPage.tsx`、`frontend/src/pages/InterviewSchedulePage.tsx`、`frontend/src/pages/VoiceInterviewPage.tsx`（入口）
- Test: `frontend/e2e/ai-not-configured.spec.ts`

**Interfaces:**
- Consumes: `useAiStatus()`、`bannerText`、`missingKinds`
- Produces: `<AiStatusBanner needs={['CHAT','EMBEDDING']} />`；`<Layout />` 在 `Outlet` 外层提供 `AiStatusContext`

- [ ] **Step 1: 写横幅组件**

```tsx
import { useNavigate } from 'react-router-dom';
import { AlertTriangle } from 'lucide-react';
import { useAiStatus } from '../hooks/useAiStatus';
import { bannerText, missingKinds } from '../pages/aiStatus';
import { ROUTES } from '../constants/routes';
import type { ProviderKind } from '../types/llmProvider';

export default function AiStatusBanner({ needs }: { needs: ProviderKind[] }) {
  const { status } = useAiStatus();
  const navigate = useNavigate();
  if (!status) return null;

  const missing = missingKinds(status, needs);
  const text = bannerText(missing, status);
  if (!text) return null;

  return (
    <div className="flex items-center gap-2 rounded-lg border border-amber-200 bg-amber-50 px-4 py-3 text-sm text-amber-900">
      <AlertTriangle className="h-4 w-4 shrink-0" />
      <span className="flex-1">{text}</span>
      <button type="button" className="underline"
        onClick={() => navigate(ROUTES.settingsFor(missing[0]))}>
        去设置
      </button>
    </div>
  );
}
```

- [ ] **Step 2: Layout 提供 context**

`components/Layout.tsx` 在包裹 `Outlet`（:241）的容器外层加 Provider，只此一处发起 `/status` 请求：

```tsx
import { AiStatusContext, useAiStatusProvider } from '../hooks/useAiStatus';
...
  return (
    <AiStatusContext.Provider value={useAiStatusProvider()}>
      <div className="...">
        ...
        <Outlet context={{ openInterviewModalWithResume }} />
      </div>
    </AiStatusContext.Provider>
  );
```

`useAiStatusProvider()` 不能直接内联在 JSX 里调用 hook —— 提到组件顶部：

```tsx
  const aiStatus = useAiStatusProvider();
  ...
    <AiStatusContext.Provider value={aiStatus}>
```

- [ ] **Step 3: 各入口接上横幅与禁用**

`KnowledgeBaseUploadPage.tsx` 的上传按钮（依赖 EMBEDDING）：

```tsx
import AiStatusBanner from '../components/AiStatusBanner';
import { useAiStatus } from '../hooks/useAiStatus';
...
  const { status } = useAiStatus();
  const embeddingMissing = missingKinds(status ?? { chat: { configured: false },
    embedding: { configured: false }, asr: { configured: false }, tts: { configured: false } },
    ['EMBEDDING']).length > 0;
...
      <AiStatusBanner needs={['EMBEDDING']} />
      <button disabled={embeddingMissing || uploading} ...>上传</button>
```

`status` 还没回来时（`null`）不要禁用按钮，否则首屏会把正常功能锁住：把上面的判断改成 `status ? missingKinds(status, ['EMBEDDING']).length > 0 : false`。`UploadPage.tsx`（CHAT）、`InterviewSchedulePage.tsx`（CHAT）、语音入口（CHAT+ASR+TTS）同样处理。

- [ ] **Step 4: 写 e2e（打桩，不依赖后端）**

`frontend/e2e/ai-not-configured.spec.ts`：

```ts
import { expect, test } from '@playwright/test';

const NOT_CONFIGURED = {
  code: 200,
  message: 'success',
  data: {
    chat: { configured: true, provider: 'DASHSCOPE', name: '百炼对话', model: 'qwen4-max' },
    embedding: { configured: false },
    asr: { configured: false },
    tts: { configured: false },
  },
};

test('向量服务未配置时上传页给出横幅且禁用上传', async ({ page }) => {
  await page.route('**/api/llm-provider/status', (route) => route.fulfill({ json: NOT_CONFIGURED }));
  await page.route('**/api/llm-provider/catalog', (route) => route.fulfill({ json: [] }));

  await page.goto('/knowledgebase/upload');

  await expect(page.getByText('向量服务尚未配置')).toBeVisible();
  await expect(page.getByRole('button', { name: /上传/ })).toBeDisabled();
});

test('后端返回 7006 时 toast 提供去设置入口', async ({ page }) => {
  await page.route('**/api/llm-provider/status', (route) => route.fulfill({
    json: { code: 200, message: 'ok', data: {
      chat: { configured: false }, embedding: { configured: false },
      asr: { configured: false }, tts: { configured: false } } },
  }));
  await page.route('**/api/knowledgebase/query**', (route) => route.fulfill({ json: {
    code: 7006, message: '尚未配置对话服务，请先在设置页完成配置', data: null,
  } }));

  await page.goto('/knowledgebase');
  await page.getByRole('button', { name: /去设置/ }).first().waitFor();
  await expect(page.getByText('尚未配置对话服务')).toBeVisible();
});
```

`package.json` 已有 `test:e2e`，本文件自动被 `playwright test` 收集，无需新脚本。

- [ ] **Step 5: 构建并跑 e2e**

Run: `cd frontend && pnpm run build && pnpm exec playwright test e2e/ai-not-configured.spec.ts`
Expected: 两条用例通过。若项目未安装浏览器内核，先 `pnpm exec playwright install chromium`（需要网络，当前环境做不了就记录为待人工执行，不要跳过用例编写）。

- [ ] **Step 6: 提交**

```bash
git add frontend/src/components frontend/src/pages frontend/e2e
git commit -m "feat(frontend): 入口页 AI 配置横幅、按钮禁用与 e2e 用例"
```

---

## 阶段六：收口验证

### Task 16: 全量校验与部署前人工清单

**Files:**
- Modify: `docs/superpowers/specs/2026-12-09-ai-provider-kind-config-design.md`（补记实施中发现的两处偏差，见 Step 5）

**Interfaces:**
- Consumes: Task 1-15 的全部产出
- Produces: 可部署的镜像与一份验收记录

- [ ] **Step 1: 后端全量**

Run: `./gradlew :app:test --no-daemon`
Expected: 除以下三类外全绿，逐条在提交信息或 PR 描述里说明：
1. 已 `@Disabled` 的 `VoiceInterviewServiceTest`、`VoiceInterviewServicePauseTest`、`VoiceInterviewPromptServiceTest`
2. 需要真实 Redis 的限流测试
3. 需要外部模型的 rag 评测类（`RagEvaluationTest` 走 `rag-eval` profile）

- [ ] **Step 2: 前端全量**

```bash
cd frontend
pnpm run build
node --test src/api/apiError.test.ts src/pages/aiStatus.test.ts
```

Expected: `tsc` 无错、构建成功、7 条纯逻辑用例通过。

- [ ] **Step 3: 静态一致性检查**

```bash
grep -rn "llm_global_setting\|LlmGlobalSetting\|supportsEmbedding\|api_key_ciphertext NOT NULL" app/src frontend/src || echo "无残留"
grep -rn "getChatClientOrDefault\|getDefaultEmbeddingModel\|default-embedding-provider" app/src frontend/src || echo "无残留"
grep -rn "app.ai.providers" app/src/main/resources || echo "无残留"
```

Expected: 三条都输出"无残留"。任何命中都是漏改，回到对应任务补。

- [ ] **Step 4: 部署前人工验收（需要能连上 PG 的环境）**

按顺序执行并记录输出，这是本计划唯一涉及真实运行环境的环节：

1. 迁移核对（Task 4 Step 3 的命令）：`\d llm_provider_config` 显示 `id bigint` / `kind smallint` / `config text not null` / `uk_llm_provider_kind_name`；`select * from llm_active_binding;` 返回 4 行且 `binding_id` 全为 NULL。
2. 只设 `APP_AI_CONFIG_ENCRYPTION_KEY` 与 PG/Redis/RustFS 连接变量，启动容器：应正常起来，**不需要任何 AI key**。
3. 打开设置页：四个分组都是空态引导。新建并启用一个 CHAT 接入点。
4. `curl -s localhost/api/llm-provider/status` → `chat.configured: true`，`model` 与填写值一致；其余三项 `false`。
5. 上传简历：成功；上传知识库文档：应返回 `code 7006` 且前端弹 toast"尚未配置向量服务"，点"去设置"跳到 `?kind=embedding` 并滚动到向量分组。
6. 补一个 EMBEDDING 接入点并启用，知识库上传成功。
7. 删除生效的 EMBEDDING 接入点 → `select * from llm_active_binding where kind = 2;` 的 `binding_id` 变 NULL（不是残留悬垂 id），且 `/api/llm-provider/status` 的 `embedding.configured` 为 false。
8. 重启容器，`status` 结果与重启前一致（验证配置不再依赖落盘文件）。
9. 语音面试：未配 ASR 时 `POST /api/voice-interview/sessions` 直接返回 7006，不进入 WS 握手。
10. 知识库向量化任务在未配置时的表现：任务状态为失败，`error` 含"设置页"，且 Redis Stream 里该消息只出现一次（验证 Task 9 的重试抑制）。

任何一条不符，记为缺陷并回到对应任务修复，不要就地改断言让它通过。

- [ ] **Step 5: 把实施中发现的两处设计偏差补回 spec**

在 `docs/superpowers/specs/2026-12-09-ai-provider-kind-config-design.md` 里修正：

1. §3.2 的 `AsrConfig.turnDetectionThreshold` 与 `TtsConfig.speechRate` 由 `Double` 改为 `Float`——DashScope SDK 的 builder 收 `Float`，用 `Double` 会在调用点强转。
2. §2.1 补一条：除删除播种外，`QwenAsrService:118-124` 与 `QwenTtsService:101-108` 的 `@PostConstruct` apiKey 空值硬校验也必须删除，否则"不配 AI key 也能启动"不成立。这是设计阶段漏掉的一项。

```bash
git add docs/superpowers/specs/2026-12-09-ai-provider-kind-config-design.md
git commit -m "docs: 补记模型配置实施中的类型与启动校验偏差"
```

- [ ] **Step 6: 汇总**

PR 描述包含：spec 路径、本计划路径、Task 4 的 `\d` 输出、Task 16 Step 4 的 10 条验收结果、以及 Step 1 里被豁免的失败项清单。

---

## 自检记录

1. **spec 覆盖**：§1 数据模型 → Task 1/4/5；§2 启动与播种 → Task 5/6/11（含 §2.1 播种删除、§2.2 加密密钥保留、§2.3 yaml 清理、§2.4 落盘与 volume）；§3 代码结构 → Task 2/3/5/6/10；§4 错误契约与前端 → Task 2/8/9/12/13/14/15；§5 测试 → 各任务 Step 1 + Task 16。spec §4.5 中"设置页两个下拉"的表述与代码不符（实际是按钮 + ConfirmDialog，`SettingsPage.tsx:403-460`），Task 14 Step 3 按实际代码删除，不影响设计意图。
2. **占位符**：无 TBD/待补；`spec` 里未定义的类型与签名均在 Task 1-6 内给出，后续任务只引用已定义的。
3. **类型一致性**：`ResolvedConfig` 七字段（Task 5）在 Task 6 `kindStatus`、Task 8 测试、Task 10 `resolveActiveAsr/Tts` 中字段顺序一致；`KindConfigCodec.parse(ProviderKind, String)` 签名在 Task 5 `toResolved`、Task 6 `toDTO/resolveConfig` 一致；`ProviderConfigDTO.config` 为 `KindConfig`，请求体 `config` 为 `Map<String, Object>`（Task 6 Step 4 说明了为何不对称：反序列化拿不到兄弟字段，无法按 kind 落型）。
4. **执行顺序依赖**：Task 5 结束时后端不编译（`LlmProviderConfigService` 仍引用旧实体列），Task 6 修复；这是有意的一组切换，中间不做部署、不跑 `bootRun`。
```

