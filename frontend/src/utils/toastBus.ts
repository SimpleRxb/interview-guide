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
  /** kind 是后端枚举名，锚点用小写查询参数，与 routes 常量保持一致。 */
  notConfigured(kind: string, message?: string) {
    emit({
      message: message ?? `尚未配置${kindLabel(kind)}服务，请先在设置页完成配置`,
      tone: 'error',
      action: { label: '去设置', to: `/settings?kind=${kind.toLowerCase()}` },
    });
  },
};

/**
 * 临时映射：Task 13 会把 label 表收进 types/llmProvider.ts，这里改为读那张表。
 * 因此保持文件内私有，不要导出、不要在其它地方复用这段 switch。
 */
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
