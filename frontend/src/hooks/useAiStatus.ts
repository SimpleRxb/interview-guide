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
      setStatus(await fetchAiStatus());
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
