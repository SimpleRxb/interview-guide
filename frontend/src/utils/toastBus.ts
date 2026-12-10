import { PROVIDER_KIND_LABELS } from '../types/llmProvider.ts';
import type { ProviderKind } from '../types/llmProvider.ts';
import { ROUTES } from '../constants/routes.ts';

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

/**
 * 同一条 toast 的身份：tone + 文案 + 锚点。去重的权威在消费方（components/Toast.tsx），
 * 因为只有它知道这条是否还在屏幕上——bus 只做通知，不抑制、不记账。
 */
export function toastKey(payload: ToastPayload): string {
  return `${payload.tone}|${payload.message}|${payload.action?.to ?? ''}`;
}

function emit(payload: ToastPayload) {
  // 快照后再逐个调用：任一订阅方抛错都不能冒泡进 axios 拦截器，也不能挡住其余订阅方。
  for (const handler of [...handlers]) {
    try {
      handler(payload);
    } catch (error) {
      console.error('toast 订阅方处理失败', error);
    }
  }
}

function fallbackMessage(kind: ProviderKind): string {
  return `尚未配置${PROVIDER_KIND_LABELS[kind]}服务，请先在设置页完成配置`;
}

export const toastBus = {
  subscribe(handler: Handler): () => void {
    handlers.add(handler);
    return () => {
      handlers.delete(handler);
    };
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
  /**
   * kind 由调用点在 axios config 上声明，多 kind 端点无法静态判缺时传 undefined，
   * 此时锚点退回设置页根路径 —— 锚错分组比不锚更糟。文案以后端 message 为权威。
   */
  notConfigured(kind: ProviderKind | undefined, message?: string) {
    emit({
      message: message ?? (kind === undefined
        ? '尚未配置 AI 服务，请先在设置页完成配置'
        : fallbackMessage(kind)),
      tone: 'error',
      action: { label: '去设置', to: kind === undefined ? ROUTES.settings : ROUTES.settingsFor(kind) },
    });
  },
};
