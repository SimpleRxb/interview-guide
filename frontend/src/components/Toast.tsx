import { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { AlertCircle, CheckCircle2, Info, X } from 'lucide-react';
import { toastBus, type ToastPayload } from '../utils/toastBus';

const ICONS = { error: AlertCircle, success: CheckCircle2, info: Info } as const;
const TONE_CLASSES = {
  error: 'border-red-200 bg-red-50 text-red-800 dark:border-red-900 dark:bg-red-950 dark:text-red-200',
  success: 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-900 dark:bg-emerald-950 dark:text-emerald-200',
  info: 'border-sky-200 bg-sky-50 text-sky-800 dark:border-sky-900 dark:bg-sky-950 dark:text-sky-200',
} as const;

const TOAST_DISMISS_MS = 5000;
/** 同屏上限：批量失败时宁可丢最旧的，也不要堆出一屏红。 */
const MAX_VISIBLE_TOASTS = 4;

type ToastItem = ToastPayload & { id: number };

export default function ToastHost() {
  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const navigate = useNavigate();
  const timers = useRef(new Map<number, ReturnType<typeof setTimeout>>());

  useEffect(() => {
    let nextId = 0;
    const unsubscribe = toastBus.subscribe((payload) => {
      const id = nextId++;
      setToasts((current) => [...current, { ...payload, id }].slice(-MAX_VISIBLE_TOASTS));
      timers.current.set(id, setTimeout(
        () => setToasts((current) => current.filter((item) => item.id !== id)),
        TOAST_DISMISS_MS,
      ));
    });
    return () => {
      unsubscribe();
      timers.current.forEach((timer) => clearTimeout(timer));
      timers.current.clear();
    };
  }, []);

  // 已经离开列表的 toast（自动消失或手动关闭）立刻撤掉计时器，免得 5s 后再触发一次无谓的重渲染。
  useEffect(() => {
    const visible = new Set(toasts.map((toast) => toast.id));
    timers.current.forEach((timer, id) => {
      if (!visible.has(id)) {
        clearTimeout(timer);
        timers.current.delete(id);
      }
    });
  }, [toasts]);

  if (toasts.length === 0) return null;

  return (
    <div className="fixed top-4 right-4 z-[100] flex flex-col gap-2" aria-live="polite">
      {toasts.map((toast) => {
        const Icon = ICONS[toast.tone];
        const action = toast.action;
        return (
          <div
            key={toast.id}
            className={`flex items-start gap-2 rounded-lg border px-4 py-3 text-sm shadow-lg ${TONE_CLASSES[toast.tone]}`}
          >
            <Icon className="mt-0.5 h-4 w-4 shrink-0" />
            <span className="max-w-xs">{toast.message}</span>
            {action && (
              <button
                type="button"
                className="ml-1 shrink-0 underline text-sm"
                onClick={() => navigate(action.to)}
              >
                {action.label}
              </button>
            )}
            <button
              type="button"
              aria-label="关闭提示"
              onClick={() => setToasts((current) => current.filter((item) => item.id !== toast.id))}
            >
              <X className="h-4 w-4 opacity-60" />
            </button>
          </div>
        );
      })}
    </div>
  );
}
