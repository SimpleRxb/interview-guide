# Flyway 数据库迁移

该目录存放 Flyway 自动执行的 PostgreSQL 数据库迁移脚本。应用启动时会按版本号执行 `V*.sql` 文件，并通过 `flyway_schema_history` 记录执行历史。

当前项目采用 Flyway 管理数据库 schema：

- `V1__init_schema.sql` 负责空库初始化。
- 后续 `V*.sql` 负责增量变更，必须保持幂等或可安全回放到对应版本状态。
- Hibernate `ddl-auto` 使用 `validate`，只校验 schema，不负责建表或改表。
- Spring AI pgvector 表结构也由 Flyway 创建，`initialize-schema` 应保持 `false`。
- 测试环境使用 H2 + `ddl-auto: create-drop`，默认关闭 Flyway。

不要用 `psql` 直接执行本目录迁移脚本，否则 Flyway 无法记录执行历史，后续启动可能出现版本状态不一致。

## V20261209__rebuild_llm_provider_config.sql

破坏性重建 `llm_provider_config` 并删除 `llm_global_setting`，不迁移旧数据。
升级该版本前必须确认旧库中的 provider 配置可以丢弃，或手工按新表结构重建。
模型类型编码：1 CHAT / 2 EMBEDDING / 3 ASR / 4 TTS，见 `ProviderKind.java`。
