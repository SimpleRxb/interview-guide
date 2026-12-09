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
