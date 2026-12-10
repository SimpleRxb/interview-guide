import { useNavigate } from 'react-router-dom';
import { AlertTriangle } from 'lucide-react';
import { useAiStatus } from '../hooks/useAiStatus';
import { bannerText, missingKinds } from '../pages/aiStatus';
import { ROUTES } from '../constants/routes';
import type { AiStatus, ProviderKind } from '../types/llmProvider';

/**
 * 按钮禁用与横幅必须同一个来源：status 为 null 表示 /status 还没回来或已经失败，
 * 这属于"信息不足"而不是"没配置"，此时既不出横幅也绝不禁用，
 * 否则首屏会把正常功能锁死，没打桩 status 的既有 e2e 也会整体变红。
 */
export function hasMissing(status: AiStatus | null, needs: ProviderKind[]): boolean {
  return status !== null && missingKinds(status, needs).length > 0;
}

/**
 * 入口页顶部的未配置引导条。needs 传该入口真正依赖的模型类型，
 * 锚点取第一个缺失项，和 toastBus 用的是同一份 ROUTES.settingsFor。
 */
export default function AiStatusBanner({ needs }: { needs: ProviderKind[] }) {
  const { status } = useAiStatus();
  const navigate = useNavigate();
  if (!status) return null;

  const missing = missingKinds(status, needs);
  const text = bannerText(missing, status);
  if (!text) return null;

  return (
    <div className="mb-6 flex items-center gap-2 rounded-lg border border-amber-200 bg-amber-50 px-4 py-3 text-sm text-amber-900 dark:border-amber-800 dark:bg-amber-900/20 dark:text-amber-300">
      <AlertTriangle className="h-4 w-4 shrink-0" />
      <span className="flex-1">{text}</span>
      <button
        type="button"
        className="shrink-0 underline"
        onClick={() => navigate(ROUTES.settingsFor(missing[0]))}
      >
        去设置
      </button>
    </div>
  );
}
