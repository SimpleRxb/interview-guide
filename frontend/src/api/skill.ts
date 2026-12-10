import { request } from './request';

export interface CategoryDTO {
  key: string;
  label: string;
  priority: 'CORE' | 'NORMAL' | 'ALWAYS_ONE';
  ref?: string;
  shared?: boolean;
}

export interface DisplayDTO {
  icon: string;
  gradient: string;
  iconBg: string;
  iconColor: string;
}

export interface SkillDTO {
  id: string;
  name: string;
  description: string;
  categories: CategoryDTO[];
  isPreset: boolean;
  sourceJd: string | null;
  persona?: string;
  display?: DisplayDTO;
}

export const skillApi = {
  async listSkills(): Promise<SkillDTO[]> {
    return request.get<SkillDTO[]>('/api/interview/skills');
  },

  async getSkill(id: string): Promise<SkillDTO> {
    return request.get<SkillDTO>(`/api/interview/skills/${id}`);
  },

  async parseJd(jdText: string): Promise<CategoryDTO[]> {
    // 端点不在 guard 列表里，但 InterviewSkillService 直接 getChatClient()，未配置同样抛 7006。
    // 单 kind 可以锚到 ?kind=chat，同时把提示交给页面内联展示，不再叠原生 alert 和全局 toast。
    return request.post<CategoryDTO[]>('/api/interview/skills/parse-jd', { jdText }, {
      aiKind: 'CHAT',
      suppressGlobalNotFoundToast: true,
    });
  },
};
