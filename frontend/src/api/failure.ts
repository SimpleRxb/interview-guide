import { ApiError, isNotConfigured } from './apiError.ts';
import { toastBus } from '../utils/toastBus.ts';
import type { ProviderKind } from '../types/llmProvider.ts';

/** 后端 Result 里失败分支需要的两个字段，结构化接收，避免把 axios 与 import.meta.env 拖进单测。 */
export interface FailureResult {
  code: number;
  message: string;
}

/** axios config 上本模块关心的部分，只有 aiKind 与抑制开关。 */
export interface FailureConfig {
  aiKind?: ProviderKind;
  /** 调用点自带内联错误展示时，7006 不再叠加全局 toast——两处提示互相矛盾比少一处更糟。 */
  suppressGlobalNotFoundToast?: boolean;
}

/**
 * 成功拦截器的失败分支：HTTP 200 + Result.code !== 200。
 * 纯函数——不碰 import.meta.env，因此可以在 node --test 里喂假 response/config 断言。
 *
 * @returns 交给调用方 reject 的 ApiError，code 原样透传
 */
export function handleFailure(result: FailureResult, config: FailureConfig): ApiError {
  const error = new ApiError(result.message || '请求失败', result.code);
  if (isNotConfigured(error) && !config.suppressGlobalNotFoundToast) {
    // 未配置属于"必须去设置页"的错误，统一在这里冒泡，页面不必各自 try/catch 再拼一遍提示。
    // aiKind 缺省时不猜锚点：多 kind 端点上前端静态不知道缺的是哪个服务。
    toastBus.notConfigured(config.aiKind, error.message);
  }
  return error;
}
