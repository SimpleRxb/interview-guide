import { useEffect, useState } from 'react';
import { Loader2 } from 'lucide-react';
import type { ProviderItem, ProviderKind, SaveProviderRequest, VendorTemplate } from '../../types/llmProvider';
import { KIND_LABELS } from '../../pages/aiStatus';

interface Props {
  kind: ProviderKind;
  vendors: VendorTemplate[];
  editing: ProviderItem | null;
  onSubmit: (payload: SaveProviderRequest, id: number | null) => Promise<void>;
  onClose: () => void;
}

interface Field {
  key: string;
  label: string;
  type?: 'number' | 'boolean';
  /** 新建时的预填值；readOnly 字段则任何情形下都取这个值。 */
  defaultValue?: string;
  /** 后端能力钉死的字段：渲染成禁用输入，避免给出"填了会生效"的假承诺。 */
  readOnly?: boolean;
  hint?: string;
}

const FIELDS: Record<ProviderKind, Field[]> = {
  CHAT: [
    { key: 'model', label: '模型名' },
    { key: 'temperature', label: 'temperature', type: 'number' },
  ],
  EMBEDDING: [
    { key: 'model', label: '向量模型名' },
    { key: 'dimensions', label: '向量维度（固定 1024）', type: 'number', defaultValue: '1024' },
  ],
  ASR: [
    { key: 'url', label: 'WebSocket 地址' },
    { key: 'model', label: '模型名' },
    { key: 'language', label: '语言' },
    { key: 'format', label: '音频格式' },
    { key: 'sampleRate', label: '采样率', type: 'number' },
    { key: 'enableTurnDetection', label: '启用服务端断句', type: 'boolean', defaultValue: 'true' },
    { key: 'turnDetectionType', label: '断句类型' },
    { key: 'turnDetectionThreshold', label: '断句阈值', type: 'number' },
    { key: 'turnDetectionSilenceDurationMs', label: '静音判停(ms)', type: 'number' },
  ],
  TTS: [
    { key: 'model', label: '模型名' },
    { key: 'voice', label: '音色' },
    { key: 'format', label: '音频格式', defaultValue: 'pcm', readOnly: true, hint: '当前仅支持 pcm / 24000' },
    { key: 'sampleRate', label: '采样率', type: 'number', defaultValue: '24000', readOnly: true },
    { key: 'mode', label: '提交模式' },
    { key: 'languageType', label: '语言' },
    { key: 'speechRate', label: '语速', type: 'number' },
    { key: 'volume', label: '音量', type: 'number' },
  ],
};

const INPUT_CLASS = `w-full rounded-lg border border-slate-300 px-3 py-2 text-sm
  dark:border-slate-600 dark:bg-slate-900/40 dark:text-slate-100`;

function initialFields(kind: ProviderKind, editing: ProviderItem | null): Record<string, string> {
  const initial: Record<string, string> = {};
  FIELDS[kind].forEach(({ key, type, defaultValue, readOnly }) => {
    if (readOnly) {
      // DashScope 的 QwenTtsRealtimeAudioFormat 只有 PCM_24000HZ_MONO_16BIT 一个常量，
      // 编辑历史行时也把值钉回 pcm/24000，避免留下一个界面改不动、后端又不认的值。
      initial[key] = defaultValue ?? '';
      return;
    }
    if (type === 'boolean') {
      // 库里历史行的布尔值可能是 null，按后端语义显示为"是"。
      initial[key] = editing ? String(editing.config[key] !== false) : (defaultValue ?? 'false');
      return;
    }
    initial[key] = editing ? String(editing.config[key] ?? '') : (defaultValue ?? '');
  });
  return initial;
}

export default function ProviderFormModal({ kind, vendors, editing, onSubmit, onClose }: Props) {
  const supported = vendors.filter((vendor) => vendor.supportedKinds.includes(kind));
  const [provider, setProvider] = useState(
    editing?.provider ?? supported[0]?.code ?? vendors[0]?.code ?? 'DASHSCOPE',
  );
  const [name, setName] = useState(editing?.name ?? '');
  const [baseUrl, setBaseUrl] = useState(editing?.baseUrl ?? '');
  const [apiKey, setApiKey] = useState('');
  const [fields, setFields] = useState<Record<string, string>>(() => initialFields(kind, editing));
  const [saving, setSaving] = useState(false);
  const [formError, setFormError] = useState<string | null>(null);

  const template = vendors.find((vendor) => vendor.code === provider);

  // 换厂商时预填该厂商的默认地址与模型，用户已手工改过的地址不覆盖
  useEffect(() => {
    if (!template) return;
    setBaseUrl((current) => (editing ? current : current || template.defaultBaseUrl));
    setFields((current) => {
      const model = template.defaultModels?.[kind];
      return model && !current.model ? { ...current, model } : current;
    });
  }, [provider, kind, template, editing]);

  const submit = async () => {
    const config: Record<string, unknown> = {};
    FIELDS[kind].forEach(({ key, type }) => {
      const raw = fields[key]?.trim() ?? '';
      if (type === 'boolean') {
        // 布尔字段"没勾"是有效值，必须始终入键，否则后端读到 null
        config[key] = raw === 'true';
        return;
      }
      // 文本/数字留空表示不提交该键，交给后端逐字段校验并给出缺失清单
      if (!raw) return;
      config[key] = type === 'number' ? Number(raw) : raw;
    });
    setSaving(true);
    setFormError(null);
    try {
      await onSubmit(
        { kind, provider, name, baseUrl, apiKey: apiKey.trim() || undefined, config },
        editing?.id ?? null,
      );
    } catch (error) {
      setFormError(error instanceof Error ? error.message : '保存失败');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/30 p-4">
      <div className="max-h-[90vh] w-full max-w-lg overflow-y-auto rounded-xl bg-white p-6 shadow-xl
        dark:bg-slate-800">
        <h2 className="mb-4 text-lg font-semibold text-slate-800 dark:text-white">
          {editing ? '编辑' : '新建'}{KIND_LABELS[kind]}接入点
        </h2>

        <div className="space-y-3">
          <select
            aria-label="厂商"
            className={INPUT_CLASS}
            value={provider}
            onChange={(event) => setProvider(event.target.value)}
          >
            {supported.map((vendor) => (
              <option key={vendor.code} value={vendor.code}>{vendor.label}</option>
            ))}
          </select>

          <input className={INPUT_CLASS}
            placeholder="名称（同类型内唯一）" value={name} onChange={(e) => setName(e.target.value)} />
          <input className={INPUT_CLASS}
            placeholder="Base URL" value={baseUrl} onChange={(e) => setBaseUrl(e.target.value)} />
          <input className={INPUT_CLASS}
            type="password"
            placeholder={template?.requiresApiKey ? 'API Key' : 'API Key（本地推理可留空）'}
            value={apiKey} onChange={(e) => setApiKey(e.target.value)} />

          {FIELDS[kind].map((field) => field.type === 'boolean' ? (
            <label key={field.key}
              className="flex cursor-pointer items-center justify-between gap-3 rounded-lg
                border border-slate-300 px-3 py-2 text-sm dark:border-slate-600">
              <span>{field.label}</span>
              <span className="flex items-center gap-2 text-slate-500 dark:text-slate-400">
                {fields[field.key] === 'true' ? '是' : '否'}
                <input
                  type="checkbox"
                  className="h-4 w-4 accent-primary-600"
                  checked={fields[field.key] === 'true'}
                  onChange={(e) => setFields((current) => ({ ...current, [field.key]: String(e.target.checked) }))}
                />
              </span>
            </label>
          ) : (
            <div key={field.key}>
              <input className={`${INPUT_CLASS} ${field.readOnly
                ? 'cursor-not-allowed bg-slate-50 text-slate-500 dark:bg-slate-700/50 dark:text-slate-400'
                : ''}`}
                placeholder={field.label} type={field.type === 'number' ? 'number' : 'text'}
                readOnly={field.readOnly} disabled={field.readOnly} value={fields[field.key]}
                onChange={(e) => setFields((current) => ({ ...current, [field.key]: e.target.value }))} />
              {field.hint && (
                <p className="mt-1 text-xs text-slate-500 dark:text-slate-400">{field.hint}</p>
              )}
            </div>
          ))}

          {editing && (
            <p className="text-xs text-slate-500 dark:text-slate-400">留空 API Key 表示保留已保存的密钥。</p>
          )}

          {formError && (
            <p role="alert" className="rounded-lg bg-red-50 px-3 py-2 text-xs text-red-600
              dark:bg-red-900/30 dark:text-red-300">
              {formError}
            </p>
          )}
        </div>

        <div className="mt-5 flex justify-end gap-2">
          <button type="button" className="rounded-lg px-4 py-2 text-sm text-slate-600
            hover:bg-slate-100 dark:text-slate-300 dark:hover:bg-slate-700"
            onClick={onClose}>取消</button>
          <button type="button" disabled={saving}
            className="inline-flex items-center gap-2 rounded-lg bg-slate-900 px-4 py-2 text-sm text-white
              disabled:cursor-not-allowed disabled:opacity-60 dark:bg-primary-600"
            onClick={submit}>
            {saving ? (
              <>
                <Loader2 className="h-4 w-4 animate-spin" />
                保存中...
              </>
            ) : (
              '保存'
            )}
          </button>
        </div>
      </div>
    </div>
  );
}
