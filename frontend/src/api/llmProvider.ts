import request from './request';
import type {
  ActivateRequest,
  AiStatus,
  ProviderItem,
  ProviderKind,
  ProviderTestResult,
  SaveProviderRequest,
  UpdateProviderRequest,
  VendorTemplate,
} from '../types/llmProvider';

/**
 * 让拦截器知道这次调用依赖哪个模型类型，未配置时提示能跳到正确的设置锚点。
 * 走 axios config 而不是请求头：后端不消费这个值，也不必为它放宽 CORS。
 */
function kindConfig(kind: ProviderKind) {
  return { aiKind: kind } as const;
}

export const listProviderConfigs = (kind?: ProviderKind) =>
  request.get<ProviderItem[]>('/api/llm-provider/configs', { params: kind ? { kind } : {} });

export const getProviderConfig = (id: number) =>
  request.get<ProviderItem>(`/api/llm-provider/configs/${id}`);

export const createProviderConfig = (payload: SaveProviderRequest) =>
  request.post<number>('/api/llm-provider/configs', payload, kindConfig(payload.kind));

/** 后端语义：payload 里省略的字段表示不改，apiKey 传空串表示清除已保存的 key。 */
export const updateProviderConfig = (id: number, payload: UpdateProviderRequest, kind: ProviderKind) =>
  request.put<void>(`/api/llm-provider/configs/${id}`, payload, kindConfig(kind));

export const deleteProviderConfig = (id: number) =>
  request.delete<void>(`/api/llm-provider/configs/${id}`);

/** payload.id 为 null 表示取消该类型的启用。 */
export const activateProvider = (payload: ActivateRequest) =>
  request.put<void>('/api/llm-provider/active', payload, kindConfig(payload.kind));

/** 后端只收路径变量，没有请求体，body 位必须留 undefined 才能带上 config。 */
export const testProviderConfig = (id: number, kind: ProviderKind) =>
  request.post<ProviderTestResult>(`/api/llm-provider/configs/${id}/test`, undefined, kindConfig(kind));

export const fetchAiStatus = () =>
  request.get<AiStatus>('/api/llm-provider/status');

export const fetchVendorCatalog = () =>
  request.get<VendorTemplate[]>('/api/llm-provider/catalog');
