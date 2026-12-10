import assert from 'node:assert/strict';
import test from 'node:test';
import { AI_NOT_CONFIGURED, ApiError, isNotConfigured } from './apiError.ts';
import { toastBus, toastKey, type ToastPayload } from '../utils/toastBus.ts';
import { ROUTES } from '../constants/routes.ts';

test('ApiError 保留后端 code，message 不变', () => {
  const error = new ApiError('尚未配置向量服务，请先在设置页完成配置', 7006);

  assert.equal(error.code, 7006);
  assert.equal(error.message, '尚未配置向量服务，请先在设置页完成配置');
  assert.equal(error.name, 'ApiError');
  assert.ok(error instanceof Error);
  // 没带 code 的普通失败仍然可用
  assert.equal(new ApiError('请求失败').code, undefined);
});

test('isNotConfigured 只认 7006', () => {
  assert.equal(AI_NOT_CONFIGURED, 7006);
  assert.equal(isNotConfigured(new ApiError('x', 7006)), true);
  assert.equal(isNotConfigured(new ApiError('x', 7001)), false);
  assert.equal(isNotConfigured(new ApiError('x')), false);
  assert.equal(isNotConfigured(new Error('x')), false);
  assert.equal(isNotConfigured(undefined), false);
  // 反鸭子类型：同 shape 的字面量不是 ApiError，不能被当成 7006
  assert.equal(isNotConfigured({ code: 7006, message: 'x' }), false);
});

test('toastBus 把 error 事件推给订阅者，并在退订后停止推送', () => {
  const seen: ToastPayload[] = [];
  const unsubscribe = toastBus.subscribe((payload) => seen.push(payload));

  toastBus.error('尚未配置对话服务', { label: '去设置', to: '/settings?kind=chat' });
  assert.equal(seen.length, 1);
  assert.equal(seen[0].tone, 'error');
  assert.equal(seen[0].message, '尚未配置对话服务');
  const action = seen[0].action;
  assert.ok(action);
  assert.equal(action.label, '去设置');
  assert.equal(action.to, '/settings?kind=chat');

  toastBus.success('已保存');
  assert.equal(seen[1].tone, 'success');
  assert.equal(seen[1].message, '已保存');
  assert.equal(seen[1].action, undefined);

  toastBus.info('正在分析');
  assert.equal(seen[2].tone, 'info');

  unsubscribe();
  toastBus.error('不会再送达');
  assert.equal(seen.length, 3);
});

test('notConfigured 按 kind 生成中文文案与设置页锚点', () => {
  const seen: ToastPayload[] = [];
  const unsubscribe = toastBus.subscribe((payload) => seen.push(payload));

  toastBus.notConfigured('EMBEDDING');
  assert.equal(seen[0].tone, 'error');
  assert.equal(seen[0].message, '尚未配置向量服务，请先在设置页完成配置');
  const embeddingAction = seen[0].action;
  assert.ok(embeddingAction);
  assert.equal(embeddingAction.label, '去设置');
  assert.match(embeddingAction.to, /kind=embedding$/);
  assert.equal(embeddingAction.to, '/settings?kind=embedding');

  // aiKind 已收紧成 ProviderKind，大小写宽容不再由 toastBus 兜，交给 pages/aiStatus.ts 的 parseProviderKind
  toastBus.notConfigured('ASR');
  assert.equal(seen[1].message, '尚未配置语音识别服务，请先在设置页完成配置');
  assert.equal(seen[1].action?.to, '/settings?kind=asr');

  toastBus.notConfigured('TTS');
  assert.equal(seen[2].message, '尚未配置语音合成服务，请先在设置页完成配置');
  assert.equal(seen[2].action?.to, '/settings?kind=tts');

  // 明确知道缺的是对话服务时，锚到对话分组
  toastBus.notConfigured('CHAT');
  assert.equal(seen[3].message, '尚未配置对话服务，请先在设置页完成配置');
  assert.equal(seen[3].action?.to, '/settings?kind=chat');

  // 显式文案优先于按 kind 拼出来的兜底文案
  toastBus.notConfigured('CHAT', '尚未配置对话服务，请先在设置页完成配置（后端原文）');
  assert.equal(seen[4].message, '尚未配置对话服务，请先在设置页完成配置（后端原文）');

  unsubscribe();
});

test('kind 缺省时锚点退回设置页根路径，不带 ?kind=', () => {
  const seen: ToastPayload[] = [];
  const unsubscribe = toastBus.subscribe((payload) => seen.push(payload));

  toastBus.notConfigured(undefined);
  assert.equal(seen.length, 1);
  assert.equal(seen[0].message, '尚未配置 AI 服务，请先在设置页完成配置');
  const action = seen[0].action;
  assert.ok(action);
  assert.equal(action.to, ROUTES.settings);
  assert.equal(action.to.includes('?kind='), false);

  unsubscribe();
});

test('bus 不抑制：同 payload 连发每次都通知，去重的权威在 Toast.tsx', () => {
  const seen: ToastPayload[] = [];
  const unsubscribe = toastBus.subscribe((payload) => seen.push(payload));
  const action = { label: '去设置', to: ROUTES.settingsFor('EMBEDDING') };

  // 批量上传的 10 次同内容失败必须 10 次都到达订阅方：命中重复时在 bus 里吞掉，
  // 会让"用户关掉引导条后 2s 重试"变成静默失败（UI 不知道要重新挂一条）。
  toastBus.error('批量上传时同一条失败', action);
  toastBus.error('批量上传时同一条失败', action);
  toastBus.error('批量上传时同一条失败', action);
  assert.equal(seen.length, 3);
  assert.deepEqual(seen[1], seen[0]);

  // 7006 走 notConfigured 同样每次都通知；同屏只剩一条靠 toastKey 在 UI 侧续命。
  toastBus.notConfigured('CHAT');
  toastBus.notConfigured('CHAT');
  assert.equal(seen.length, 5);
  assert.equal(seen[3].action?.to, '/settings?kind=chat');

  unsubscribe();
});

test('toastKey 用 tone + message + 锚点三项定身份', () => {
  const embedding = ROUTES.settingsFor('EMBEDDING');
  const base: ToastPayload = { message: '尚未配置向量服务', tone: 'error', action: { label: '去设置', to: embedding } };

  // 三项相同即同一条，按钮文字不参与身份
  assert.equal(toastKey(base), toastKey({ ...base, action: { label: '前往设置', to: embedding } }));

  // 锚点不同的同文案是两条，不能被误并
  assert.notEqual(toastKey(base), toastKey({ ...base, action: { label: '去设置', to: ROUTES.settings } }));
  // 文案或 tone 不同也是两条
  assert.notEqual(toastKey(base), toastKey({ ...base, message: '另一条文案' }));
  assert.notEqual(toastKey(base), toastKey({ ...base, tone: 'success' }));

  // 边界：无 action 与 action.to 为空串落进同一个 key（实现是 `${action?.to ?? ''}`），
  // 生产路径上 success/info 都不带 action，只会走前半边，这条断言把空 to 的形状钉住。
  assert.equal(
    toastKey({ message: '已保存', tone: 'success' }),
    toastKey({ message: '已保存', tone: 'success', action: { label: '去设置', to: '' } }),
  );
});

test('单个订阅方抛错不影响其余订阅方，也不冒泡给 emit 调用方', () => {
  const seen: string[] = [];
  const throwing = toastBus.subscribe(() => {
    throw new Error('订阅方故障');
  });
  const listening = toastBus.subscribe((payload) => seen.push(payload.message));

  assert.doesNotThrow(() => toastBus.success('隔离用例'));
  assert.deepEqual(seen, ['隔离用例']);

  throwing();
  listening();
});
