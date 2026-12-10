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
      // 拦截器对非 Result 响应是原样透传的：API 地址指错时这里会拿到一段 HTML 或任意 JSON，
      // 存下来横幅会在渲染期读 status.chat 抛 TypeError 白屏，所以只接受带 chat 的形状。
      const data: unknown = await fetchAiStatus();
      if (data && typeof data === 'object' && 'chat' in data) {
        setStatus(data as AiStatus);
      }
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
