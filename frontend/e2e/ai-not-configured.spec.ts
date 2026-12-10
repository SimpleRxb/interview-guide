import { expect, test, type Route } from '@playwright/test';

const success = (route: Route, data: unknown) => route.fulfill({
  json: { code: 200, message: 'success', data },
});
const failure = (route: Route, code: number, message: string) => route.fulfill({
  json: { code, message, data: null },
});

/** 后端 KindStatus 是 @JsonInclude(NON_NULL)：未配置时只有 configured=false，不要"补齐"空串。 */
const configured = (provider: string, name: string, model: string) => ({
  configured: true, provider, name, model,
});
const missing = { configured: false };

const file = (name: string) => ({ name, mimeType: 'text/plain', buffer: Buffer.from(`未配置用例 ${name}`) });

const knowledgeBase = {
  id: 11,
  name: '向量化完成的知识库',
  category: null,
  originalFilename: 'kb-11.txt',
  fileSize: 2048,
  contentType: 'text/plain',
  uploadedAt: '2026-12-01T09:00:00',
  lastAccessedAt: '2026-12-08T09:00:00',
  accessCount: 3,
  questionCount: 1,
  vectorStatus: 'COMPLETED',
  vectorError: null,
  chunkCount: 12,
  questionGenStatus: 'COMPLETED',
  questionGenError: null,
};

// 发起语音面试需要 CHAT + ASR + TTS，这里只配好对话，缺的是语音识别与语音合成。
const CHAT_ONLY = {
  chat: configured('DASHSCOPE', '百炼对话', 'qwen4-max'),
  embedding: missing,
  asr: missing,
  tts: missing,
};
const NOTHING_CONFIGURED = {
  chat: missing, embedding: missing, asr: missing, tts: missing,
};
const ALL_CONFIGURED = {
  chat: configured('DASHSCOPE', '百炼对话', 'qwen4-max'),
  embedding: configured('DASHSCOPE', '百炼向量', 'text-embedding-v4'),
  asr: configured('DASHSCOPE', '百炼识别', 'paraformer-realtime-v2'),
  tts: configured('DASHSCOPE', '百炼合成', 'cosyvoice-v2'),
};

test('语音模式缺 ASR/TTS 时横幅引导去设置并禁用开始面试', async ({ page }) => {
  await page.route('**/api/llm-provider/status', route => success(route, CHAT_ONLY));
  await page.goto('/interview-hub');

  // ?mode 不在 URL 上，先进入语音模式，门禁才按 CHAT+ASR+TTS 计算。
  await page.getByRole('button', { name: /^语音面试\s+实时语音对话/ }).click();

  await expect(page.getByText(
    '语音识别、语音合成服务尚未配置，语音面试无法收音，请先完成配置',
    { exact: true },
  )).toBeVisible();
  await expect(page.getByRole('button', { name: '开始语音面试', exact: true })).toBeDisabled();
  await expect(page.getByRole('button', { name: '去设置', exact: true })).toBeVisible();
});

test('知识库上传缺向量服务时横幅出现、入队按钮禁用、返回按钮不受影响', async ({ page }) => {
  await page.route('**/api/llm-provider/status', route => success(route, {
    chat: configured('DASHSCOPE', '百炼对话', 'qwen4-max'),
    embedding: missing,
    asr: configured('DASHSCOPE', '百炼识别', 'paraformer-realtime-v2'),
    tts: configured('DASHSCOPE', '百炼合成', 'cosyvoice-v2'),
  }));
  await page.goto('/knowledgebase/upload');

  await page.locator('input[type=file]').setInputFiles(file('blocked.txt'));

  await expect(page.getByText(
    '向量服务尚未配置，上传的文档无法向量化，请先完成配置',
    { exact: true },
  )).toBeVisible();
  await expect(page.getByRole('button', { name: '加入上传队列 1 个文件' })).toBeDisabled();
  // 返回按钮永远不禁用：把用户锁在没有配置的页面上比少一个提示更糟。
  await expect(page.getByRole('button', { name: '返回知识库', exact: true })).toBeEnabled();
});

test('四类服务齐备时入口页不出现横幅，按钮照常可用', async ({ page }) => {
  await page.route('**/api/llm-provider/status', route => success(route, ALL_CONFIGURED));
  await page.goto('/knowledgebase/upload');
  await page.locator('input[type=file]').setInputFiles(file('ready.txt'));

  await expect(page.getByText('服务尚未配置')).toHaveCount(0);
  await expect(page.getByRole('button', { name: '加入上传队列 1 个文件' })).toBeEnabled();
});

test('status 请求失败时信息不足，既不出横幅也不禁用按钮', async ({ page }) => {
  await page.route('**/api/llm-provider/status', route => route.abort());
  await page.goto('/knowledgebase/upload');
  await page.locator('input[type=file]').setInputFiles(file('unknown.txt'));

  // 首屏拿不到状态属于"未知"而不是"没配"，禁用了就会把正常功能锁死。
  await expect(page.getByText('服务尚未配置')).toHaveCount(0);
  await expect(page.getByRole('button', { name: '加入上传队列 1 个文件' })).toBeEnabled();
});

test('问答建会话返回 7006 时 toast 给出未配置提示与去设置入口', async ({ page }) => {
  await page.route('**/api/llm-provider/status', route => success(route, NOTHING_CONFIGURED));
  await page.route('**/api/knowledgebase/list*', route => success(route, [knowledgeBase]));
  await page.route('**/api/rag-chat/sessions', route => {
    // 同一个 URL 承担"列表"和"建会话"两件事：列表成功，建会话按后端那样回 200 + code 7006。
    if (route.request().method() === 'POST') {
      return failure(route, 7006, '尚未配置对话服务，请先在设置页完成配置');
    }
    return success(route, []);
  });
  await page.goto('/knowledgebase/chat');

  await page.getByText('向量化完成的知识库', { exact: true }).click();
  await page.getByPlaceholder('输入您的问题...').fill('这份文档讲了什么');
  await page.getByRole('button', { name: '发送', exact: true }).click();

  await expect(page.getByText('尚未配置对话服务，请先在设置页完成配置', { exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: '去设置', exact: true })).toBeVisible();
});
