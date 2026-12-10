export type ProviderKind = 'CHAT' | 'EMBEDDING' | 'ASR' | 'TTS';

/**
 * 四类模型的中文名，与后端 ProviderKind.label() 同表。
 * 设置页锚点、横幅文案、toast 文案都读这一份，不要再建第二张表。
 */
export const PROVIDER_KIND_LABELS: Record<ProviderKind, string> = {
  CHAT: '对话',
  EMBEDDING: '向量',
  ASR: '语音识别',
  TTS: '语音合成',
};

export interface ChatConfig {
  model: string;
  temperature?: number;
}

export interface EmbeddingConfig {
  model: string;
  /** 后端 KindConfigCodec 只接受 1024（对齐 EmbeddingConfig.VECTOR_STORE_DIMENSIONS），填别的值保存时会被拒。 */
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

/** 后端 ProviderConfigDTO：id 是 bigint，config 是各模型类型的运行期形态。 */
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

/** 后端 UpdateProviderConfigRequest：省略字段表示不改，apiKey 传空串表示清除已保存的 key。 */
export type UpdateProviderRequest = Partial<Omit<SaveProviderRequest, 'kind' | 'provider'>>;

/** id 为 null 表示取消该类型的启用。 */
export interface ActivateRequest {
  kind: ProviderKind;
  id: number | null;
}

export interface ProviderTestResult {
  success: boolean;
  message: string;
  model: string;
}

/** 后端 KindStatus 是 NON_NULL 序列化，未配置时 provider/name/model 整个键消失。 */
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
