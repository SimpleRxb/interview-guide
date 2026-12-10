import assert from 'node:assert/strict';
import test from 'node:test';
import { handleFailure } from './failure.ts';
import { ApiError } from './apiError.ts';
import { toastBus, type ToastPayload } from '../utils/toastBus.ts';
import { ROUTES } from '../constants/routes.ts';

function collect(): { seen: ToastPayload[]; stop: () => void } {
  const seen: ToastPayload[] = [];
  const unsubscribe = toastBus.subscribe((payload) => seen.push(payload));
  return { seen, stop: unsubscribe };
}

test('失败分支把后端 code 原样透进 ApiError', () => {
  const error = handleFailure({ code: 7001, message: '知识库不存在' }, {});

  assert.ok(error instanceof ApiError);
  assert.equal(error.code, 7001);
  assert.equal(error.message, '知识库不存在');
});

test('message 为空时保留既有兜底文案，code 仍然带上', () => {
  const error = handleFailure({ code: 5000, message: '' }, {});

  assert.equal(error.message, '请求失败');
  assert.equal(error.code, 5000);
});

test('非 7006 的失败不发 toast', () => {
  const { seen, stop } = collect();

  handleFailure({ code: 4001, message: '参数不合法（非 7006 用例）' }, { aiKind: 'CHAT' });
  assert.equal(seen.length, 0);

  stop();
});

test('7006 且调用点未带 aiKind 时，锚点退回设置页且不含 ?kind=', () => {
  const { seen, stop } = collect();

  const error = handleFailure(
    { code: 7006, message: '尚未配置向量服务，请先在设置页完成配置（缺省锚点用例）' },
    {},
  );

  assert.equal(seen.length, 1);
  assert.equal(seen[0].message, error.message);
  assert.equal(seen[0].action?.to, ROUTES.settings);
  assert.equal(seen[0].action?.to.includes('?kind='), false);

  stop();
});

test('7006 带 aiKind 时锚到该类别的设置分组', () => {
  const { seen, stop } = collect();

  handleFailure(
    { code: 7006, message: '尚未配置语音识别服务，请先在设置页完成配置（带锚点用例）' },
    { aiKind: 'ASR' },
  );

  assert.equal(seen.length, 1);
  assert.equal(seen[0].action?.to, ROUTES.settingsFor('ASR'));

  stop();
});

test('一次失败恰发一条通知，同内容重复失败每次都送达', () => {
  const { seen, stop } = collect();
  const result = { code: 7006, message: '尚未配置对话服务，请先在设置页完成配置（去重用例）' };

  handleFailure(result, { aiKind: 'CHAT' });
  assert.equal(seen.length, 1);

  // bus 不做抑制：同内容重复也要到达订阅方，否则用户关掉引导条后重试会毫无反馈。
  // "同屏只有一条"由 Toast.tsx 按 toastKey 续命实现，不在这个出口上。
  handleFailure(result, { aiKind: 'CHAT' });
  handleFailure(result, { aiKind: 'CHAT' });
  assert.equal(seen.length, 3);
  assert.equal(seen[2].action?.to, ROUTES.settingsFor('CHAT'));

  stop();
});
