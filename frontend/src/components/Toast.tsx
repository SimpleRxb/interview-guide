import { useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { AlertCircle, CheckCircle2, Info, X } from 'lucide-react';
import { toastBus, toastKey, type ToastPayload } from '../utils/toastBus';

const ICONS = { error: AlertCircle, success: CheckCircle2, info: Info } as const;
const TONE_CLASSES = {
  error: 'border-red-200 bg-red-50 text-red-800 dark:border-red-900 dark:bg-red-950 dark:text-red-200',
  success: 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-900 dark:bg-emerald-950 dark:text-emerald-200',
  info: 'border-sky-200 bg-sky-50 text-sky-800 dark:border-sky-900 dark:bg-sky-950 dark:text-sky-200',
} as const;

const TOAST_DISMISS_MS = 5000;
/** 同屏上限：批量失败时宁可丢最旧的，也不要堆出一屏红。 */
const MAX_VISIBLE_TOASTS = 4;

type ToastItem = ToastPayload & { id: number; key: string; count: number };

export default function ToastHost() {
  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const navigate = useNavigate();
  const timers = useRef(new Map<number, ReturnType<typeof setTimeout>>());
  /** 当前在屏幕上那几条的身份 → id。去重与续命都读这张表，条目离屏时必须同步撤掉。 */
  const idsByKey = useRef(new Map<string, number>());

  function dismiss(id: number) {
    const timer = timers.current.get(id);
    if (timer !== undefined) {
      clearTimeout(timer);
      timers.current.delete(id);
    }
    idsByKey.current.forEach((mappedId, key) => {
      if (mappedId === id) idsByKey.current.delete(key);
    });
    setToasts((current) => current.filter((item) => item.id !== id));
  }

  useEffect(() => {
    let nextId = 0;
    function armTimer(id: number) {
      timers.current.set(id, setTimeout(() => dismiss(id), TOAST_DISMISS_MS));
    }
    const unsubscribe = toastBus.subscribe((payload) => {
      const key = toastKey(payload);
      const visibleId = idsByKey.current.get(key);
      if (visibleId !== undefined) {
        // 同一条还挂在屏幕上：不新起，只把它的消失计时重新挂上并累计次数，
        // 于是批量失败期间引导条会一直在，而不是 5s 后先消失。
        clearTimeout(timers.current.get(visibleId));
        armTimer(visibleId);
        setToasts((current) => current.map((item) => (
          item.id === visibleId ? { ...item, count: item.count + 1 } : item
        )));
        return;
      }
      const id = nextId++;
      idsByKey.current.set(key, id);
      setToasts((current) => [...current, { ...payload, id, key, count: 1 }].slice(-MAX_VISIBLE_TOASTS));
      armTimer(id);
    });
    return () => {
      unsubscribe();
      timers.current.forEach((timer) => clearTimeout(timer));
      timers.current.clear();
      idsByKey.current.clear();
    };
  }, []);

  // 已经离开列表的 toast（自动消失、手动关闭、被同屏上限挤掉）立刻撤掉计时器与 key 索引，
  // 免得同内容的下一次事件去续一条已经不存在的 toast。
  useEffect(() => {
    const visible = new Set(toasts.map((toast) => toast.id));
    timers.current.forEach((timer, id) => {
      if (!visible.has(id)) {
        clearTimeout(timer);
        timers.current.delete(id);
      }
    });
    idsByKey.current.forEach((id, key) => {
      if (!visible.has(id)) idsByKey.current.delete(key);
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
            {toast.count > 1 && (
              <span className="text-xs opacity-70">×{toast.count}</span>
            )}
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
              onClick={() => dismiss(toast.id)}
            >
              <X className="h-4 w-4 opacity-60" />
            </button>
          </div>
        );
      })}
    </div>
  );
}
