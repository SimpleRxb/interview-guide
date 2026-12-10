import assert from 'node:assert/strict';
import test from 'node:test';
import { AI_NOT_CONFIGURED, ApiError, isNotConfigured } from './apiError.ts';
import { toastBus, type ToastPayload } from '../utils/toastBus.ts';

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

  // 后端枚举名大小写不敏感，锚点统一小写
  toastBus.notConfigured('asr');
  assert.equal(seen[1].message, '尚未配置语音识别服务，请先在设置页完成配置');
  assert.equal(seen[1].action?.to, '/settings?kind=asr');

  toastBus.notConfigured('TTS');
  assert.equal(seen[2].message, '尚未配置语音合成服务，请先在设置页完成配置');
  assert.equal(seen[2].action?.to, '/settings?kind=tts');

  // 拦截器未带 aiKind 时按 CHAT 兜底
  toastBus.notConfigured('CHAT');
  assert.equal(seen[3].message, '尚未配置对话服务，请先在设置页完成配置');
  assert.equal(seen[3].action?.to, '/settings?kind=chat');

  // 显式文案优先于按 kind 拼出来的兜底文案
  toastBus.notConfigured('CHAT', '尚未配置对话服务，请先在设置页完成配置（后端原文）');
  assert.equal(seen[4].message, '尚未配置对话服务，请先在设置页完成配置（后端原文）');

  unsubscribe();
});
