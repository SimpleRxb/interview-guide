import test from 'node:test';
import assert from 'node:assert/strict';
import { bannerText, missingKinds, parseProviderKind } from './aiStatus.ts';
import type { AiStatus } from '../types/llmProvider.ts';

const ready: AiStatus = {
  chat: { configured: true, provider: 'DASHSCOPE', name: '百炼对话', model: 'qwen4-max' },
  embedding: { configured: true, provider: 'DASHSCOPE', name: '百炼向量', model: 'text-embedding-v3' },
  asr: { configured: true, provider: 'DASHSCOPE', name: '百炼语音识别', model: 'qwen3-asr-flash-realtime' },
  tts: { configured: true, provider: 'DASHSCOPE', name: '百炼语音合成', model: 'qwen3-tts-flash-realtime' },
};

test('全部就绪时没有缺失项', () => {
  assert.deepEqual(missingKinds(ready, ['CHAT', 'EMBEDDING']), []);
});

test('按调用所需列出缺失的服务', () => {
  const status = { ...ready, embedding: { configured: false } };
  assert.deepEqual(missingKinds(status, ['CHAT', 'EMBEDDING']), ['EMBEDDING']);
});

test('横幅文案带出缺失服务名', () => {
  const status = { ...ready, embedding: { configured: false } };
  assert.equal(bannerText(missingKinds(status, ['CHAT', 'EMBEDDING'])),
    '向量服务尚未配置，上传的文档无法向量化，请先完成配置');
});

test('对话服务缺失时文案覆盖分析出题与面试三个入口', () => {
  const status = { ...ready, chat: { configured: false } };
  assert.equal(bannerText(missingKinds(status, ['CHAT'])),
    '对话服务尚未配置，分析、出题与面试无法进行，请先完成配置');
});

test('多个缺失时合并成一句', () => {
  const status = { ...ready, asr: { configured: false }, tts: { configured: false } };
  assert.match(bannerText(missingKinds(status, ['CHAT', 'ASR', 'TTS'])) ?? '',
    /语音识别、语音合成/);
});

test('全部就绪时不显示横幅', () => {
  assert.equal(bannerText([]), null);
});

test('parseProviderKind 大小写宽容地认得合法类别', () => {
  assert.equal(parseProviderKind('embedding'), 'EMBEDDING');
});

test('parseProviderKind 拒绝白名单外的取值', () => {
  assert.equal(parseProviderKind('bogus'), null);
});
