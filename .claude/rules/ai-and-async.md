---
paths:
  - "app/src/main/java/interview/guide/common/ai/**/*.java"
  - "app/src/main/java/interview/guide/common/annotation/**/*.java"
  - "app/src/main/java/interview/guide/common/aspect/**/*.java"
  - "app/src/main/java/interview/guide/common/async/**/*.java"
  - "app/src/main/java/interview/guide/modules/**/listener/**/*.java"
  - "app/src/main/resources/prompts/**/*.st"
  - "app/src/main/resources/scripts/**/*.lua"
---

# AI, Rate Limit And Async Rules

## LLM Providers

- Provider 配置的唯一真相是数据库：接入点行 `llm_provider_config` + 每类模型的激活指针
  `llm_active_binding`，在设置页按 CHAT / EMBEDDING / ASR / TTS 四类增删改与启用。
  `app.ai.providers.{providerId}` 与 `app.ai.default-provider` 已作废，不再是配置来源。
- ChatClient 获取统一使用 `LlmProviderRegistry` 的无参方法，激活指针决定接入点，调用方不再传 provider 字符串。
- Provider 连通性测试要限制超时，并防止访问内网或特殊地址。
- Spring AI 2.0.0 代码优先使用非 deprecated API。

## Structured Output

- 结构化输出统一使用 `StructuredOutputInvoker` 封装重试。
- 不要在业务 Service 里复制 JSON 修复、重试和解析逻辑。
- Prompt 模板存放在 `resources/prompts/`，使用 StringTemplate `.st`。

## Rate Limit

- 接口限流使用可重复 `@RateLimit` 注解。
- 每个 `@RateLimit` 是独立维度，分别执行 Redis Lua 滑动窗口。
- Redis Key 使用 `ratelimit:{ClassName:MethodName}:dimension` 结构。
- 不要在 Controller 或 Service 中手写散落的限流逻辑。

## Redis Stream

- 生产者继承 `AbstractStreamProducer<T>`。
- 消费者继承 `AbstractStreamConsumer<T>` 并实现 `processMessage()`。
- Stream 名称、消费者组和任务常量放在 `AsyncTaskStreamConstants`。
- 消费失败最多重试 3 次，超过后标记 FAILED。例外：链上命中 `AI_NOT_CONFIGURED(7006)` 判定为
  不可重试，直接 `markFailed` + ACK 不重投（`AbstractStreamConsumer.isNonRetryable`）；
  落库文案取链级 7006 的 message，因此含「请先在设置页完成配置」这类可操作指引。
- 异步处理前校验实体是否存在；已删除实体直接 ACK 丢弃。
