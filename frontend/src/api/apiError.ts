/**
 * 业务失败错误：保留后端 Result.code，便于调用方按错误码分支（如 7006 未配置 AI）。
 */
export class ApiError extends Error {
  readonly code?: number;

  constructor(message: string, code?: number) {
    super(message);
    this.name = 'ApiError';
    this.code = code;
  }
}

/** 与后端 ErrorCode.AI_NOT_CONFIGURED 保持一致：尚未配置 AI 接入点。 */
export const AI_NOT_CONFIGURED = 7006;

export function isNotConfigured(error: unknown): error is ApiError {
  return error instanceof ApiError && error.code === AI_NOT_CONFIGURED;
}
