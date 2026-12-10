import { PROVIDER_KIND_LABELS } from '../types/llmProvider.ts';
import type { AiStatus, KindStatus, ProviderKind } from '../types/llmProvider.ts';

/** 保留这个导出名：设置页与横幅都按 KIND_LABELS 取中文类别名。 */
export const KIND_LABELS: Record<ProviderKind, string> = PROVIDER_KIND_LABELS;

const ACTIONS: Record<ProviderKind, string> = {
  CHAT: '分析、出题与面试无法进行',
  EMBEDDING: '上传的文档无法向量化',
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

/**
 * 文案只由缺失项决定，status 是 brief 定下的调用形状（Task 14/15 传的是同一个对象），
 * 当前文案用不到它，因此按 TS 约定加下划线前缀让 noUnusedParameters 放行。
 */
export function bannerText(missing: ProviderKind[], _status: AiStatus): string | null {
  if (missing.length === 0) return null;
  const names = missing.map((kind) => KIND_LABELS[kind]).join('、');
  const effect = ACTIONS[missing[0]];
  return `${names}服务尚未配置，${effect}，请先完成配置`;
}

export function activeName(status: AiStatus, kind: ProviderKind): string | null {
  const entry = toKindStatus(status, kind);
  return entry?.configured ? `${entry.name} · ${entry.model}` : null;
}

export function parseProviderKind(value: string | null | undefined): ProviderKind | null {
  const upper = value?.toUpperCase();
  if (!upper) return null;
  return isProviderKind(upper) ? upper : null;
}

function isProviderKind(value: string): value is ProviderKind {
  return Object.prototype.hasOwnProperty.call(PROVIDER_KIND_LABELS, value);
}
