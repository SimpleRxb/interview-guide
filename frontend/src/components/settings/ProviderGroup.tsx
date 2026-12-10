import { BadgeCheck, Loader2, Pencil, PlugZap, Trash2 } from 'lucide-react';
import type { ProviderItem, ProviderKind } from '../../types/llmProvider';
import { PROVIDER_KIND_LABELS } from '../../types/llmProvider';

interface Props {
  kind: ProviderKind;
  items: ProviderItem[];
  onActivate: (kind: ProviderKind, id: number | null) => void;
  onEdit: (item: ProviderItem) => void;
  onDelete: (item: ProviderItem) => void;
  onTest: (item: ProviderItem) => void;
  /** 正在跑连通性测试的行 id；非空时整组测试按钮置灰，防连点重复出站 HTTP */
  testingId: number | null;
  /** 正在切换启用的目标行 id，'all' 表示正在停用当前启用项 */
  activatingId: number | 'all' | null;
}

const ICON_BUTTON_CLASS = `flex h-8 w-8 items-center justify-center rounded-lg transition-colors
  hover:bg-slate-100 dark:hover:bg-slate-700/60 disabled:cursor-not-allowed disabled:opacity-50`;

export default function ProviderGroup({
  kind, items, onActivate, onEdit, onDelete, onTest, testingId, activatingId,
}: Props) {
  const activeId = items.find((item) => item.active)?.id ?? null;

  return (
    <section className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm
      dark:border-slate-700 dark:bg-slate-800">
      <header className="mb-4 flex items-center justify-between">
        <div>
          <h3 className="text-base font-semibold text-slate-800 dark:text-white">{PROVIDER_KIND_LABELS[kind]}服务</h3>
          <p className="text-xs text-slate-500 dark:text-slate-400">
            {activeId ? '已启用' : `未启用${PROVIDER_KIND_LABELS[kind]}接入点，相关功能会提示未配置`}
          </p>
        </div>
        <span className="text-xs text-slate-400 dark:text-slate-500">{items.length} 个接入点</span>
      </header>

      {items.length === 0 ? (
        <p className="rounded-lg bg-slate-50 px-4 py-6 text-center text-sm text-slate-500
          dark:bg-slate-900/30 dark:text-slate-400">
          还没有{PROVIDER_KIND_LABELS[kind]}接入点，先新建一个再启用。
        </p>
      ) : (
        <ul className="divide-y divide-slate-100 dark:divide-slate-700/60">
          {items.map((item) => (
            <li key={item.id} className="flex items-center gap-3 py-3">
              <button
                type="button"
                aria-label={`${item.active ? '停用' : '启用'} ${item.name}`}
                disabled={activatingId !== null}
                onClick={() => onActivate(kind, item.active ? null : item.id)}
                className={`${ICON_BUTTON_CLASS} ${
                  item.active ? 'text-emerald-600 dark:text-emerald-400' : 'text-slate-300 hover:text-slate-400'
                }`}
              >
                {(activatingId === item.id || (activatingId === 'all' && item.active))
                  ? <Loader2 className="h-5 w-5 animate-spin" />
                  : <BadgeCheck className="h-5 w-5" />}
              </button>
              <div className="min-w-0 flex-1">
                <p className="truncate text-sm font-medium text-slate-800 dark:text-slate-100">{item.name}</p>
                <p className="truncate text-xs text-slate-500 dark:text-slate-400">
                  {item.provider} · {String(item.config.model ?? '')} · {item.maskedApiKey ?? '无需 Key'}
                </p>
              </div>
              <button type="button" title="连通性测试" aria-label={`测试 ${item.name}`}
                disabled={testingId !== null}
                onClick={() => onTest(item)} className={ICON_BUTTON_CLASS}>
                {testingId === item.id
                  ? <Loader2 className="h-4 w-4 animate-spin text-slate-400" />
                  : <PlugZap className="h-4 w-4 text-slate-400" />}
              </button>
              <button type="button" title="编辑" aria-label={`编辑 ${item.name}`}
                onClick={() => onEdit(item)} className={ICON_BUTTON_CLASS}>
                <Pencil className="h-4 w-4 text-slate-400" />
              </button>
              <button type="button" title="删除" aria-label={`删除 ${item.name}`}
                onClick={() => onDelete(item)} className={ICON_BUTTON_CLASS}>
                <Trash2 className="h-4 w-4 text-red-400" />
              </button>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
