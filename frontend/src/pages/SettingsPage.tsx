import { useCallback, useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { motion, AnimatePresence } from 'framer-motion';
import { Loader2, Plus, Settings, X } from 'lucide-react';
import {
  activateProvider,
  createProviderConfig,
  deleteProviderConfig,
  fetchVendorCatalog,
  listProviderConfigs,
  testProviderConfig,
  updateProviderConfig,
} from '../api/llmProvider';
import ProviderFormModal from '../components/settings/ProviderFormModal';
import ProviderGroup from '../components/settings/ProviderGroup';
import { useAiStatus } from '../hooks/useAiStatus';
import { toastBus } from '../utils/toastBus';
import { KIND_LABELS, parseProviderKind } from './aiStatus';
import type { ProviderItem, ProviderKind, SaveProviderRequest, VendorTemplate } from '../types/llmProvider';

const KIND_ORDER: ProviderKind[] = ['CHAT', 'EMBEDDING', 'ASR', 'TTS'];

export default function SettingsPage() {
  const [searchParams] = useSearchParams();
  const { refresh } = useAiStatus();
  const [configs, setConfigs] = useState<ProviderItem[]>([]);
  const [vendors, setVendors] = useState<VendorTemplate[]>([]);
  const [modal, setModal] = useState<{ kind: ProviderKind; editing: ProviderItem | null } | null>(null);
  const [pendingDelete, setPendingDelete] = useState<ProviderItem | null>(null);
  const [pendingDeactivate, setPendingDeactivate] = useState<{ kind: ProviderKind; item: ProviderItem } | null>(null);
  const [loading, setLoading] = useState(true);
  const [deleting, setDeleting] = useState(false);
  const [testingId, setTestingId] = useState<number | null>(null);
  const [activatingId, setActivatingId] = useState<number | 'all' | null>(null);
  const [pageError, setPageError] = useState<string | null>(null);

  // 只接受四种合法类型：?kind=bogus 时不高亮、不滚动，比渲染出 "undefined服务" 好
  const focusKind = parseProviderKind(searchParams.get('kind'));

  const loadData = useCallback(async () => {
    try {
      const [configList, catalog] = await Promise.all([listProviderConfigs(), fetchVendorCatalog()]);
      setConfigs(configList);
      setVendors(catalog);
      setPageError(null);
    } catch (error) {
      console.error('Failed to load settings:', error);
      setPageError(error instanceof Error ? error.message : '加载接入点失败');
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => { loadData(); }, [loadData]);

  // 依赖加 loading：零行库上 configs.length 恒为 0 不再变化，等 loading 落位后才滚得到锚点
  useEffect(() => {
    if (loading || !focusKind) return;
    document.getElementById(`group-${focusKind.toLowerCase()}`)
      ?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }, [focusKind, loading, configs.length]);

  const handleActivate = async (kind: ProviderKind, id: number | null): Promise<boolean> => {
    // in-flight 守卫：连点会重复打后端，返回 false 让调用方（停用确认框）保持现场
    if (activatingId !== null) return false;
    setActivatingId(id ?? 'all');
    try {
      await activateProvider({ kind, id });
      await Promise.all([loadData(), refresh()]);
      toastBus.success(id ? `${KIND_LABELS[kind]}服务已启用` : `已停用${KIND_LABELS[kind]}服务`);
      return true;
    } catch (error) {
      setPageError(error instanceof Error ? error.message : '操作失败');
      return false;
    } finally {
      setActivatingId(null);
    }
  };

  // 停用（id 为 null）会把整类立刻打成未配置，需要确认；启用某条正常项仍然一键
  const handleGroupActivate = (kind: ProviderKind, id: number | null) => {
    if (id === null) {
      const active = configs.find((item) => item.kind === kind && item.active);
      if (active) {
        // 确认框内联展示的是 pageError，开框前必须清掉上一次的失败，否则旧文案会被误读成本次操作的结果
        setPageError(null);
        setPendingDeactivate({ kind, item: active });
        return;
      }
    }
    void handleActivate(kind, id);
  };

  const handleConfirmDeactivate = async () => {
    if (!pendingDeactivate) return;
    if (await handleActivate(pendingDeactivate.kind, null)) {
      setPendingDeactivate(null);
    }
  };

  const handleSubmit = async (payload: SaveProviderRequest, id: number | null) => {
    // 失败时把异常抛给弹窗就地展示，设置页不再叠一层 toast
    if (id) {
      await updateProviderConfig(id, {
        name: payload.name, baseUrl: payload.baseUrl,
        apiKey: payload.apiKey, config: payload.config,
      }, payload.kind);
    } else {
      await createProviderConfig(payload);
    }
    setModal(null);
    await Promise.all([loadData(), refresh()]);
    toastBus.success('已保存');
  };

  const handleTest = async (item: ProviderItem) => {
    // 连通性测试是真出站 HTTP（服务端还有重试环），一次只允许在飞一条
    if (testingId !== null) return;
    setTestingId(item.id);
    try {
      const result = await testProviderConfig(item.id, item.kind);
      if (result.success) {
        toastBus.success(result.message);
      } else {
        toastBus.error(result.message);
      }
    } catch (error) {
      setPageError(error instanceof Error ? error.message : '连接测试失败');
    } finally {
      setTestingId(null);
    }
  };

  const handleConfirmDelete = async () => {
    if (!pendingDelete) return;
    setDeleting(true);
    try {
      await deleteProviderConfig(pendingDelete.id);
      setPendingDelete(null);
      await Promise.all([loadData(), refresh()]);
      toastBus.success('Provider 已删除');
    } catch (error) {
      setPageError(error instanceof Error ? error.message : '删除失败');
    } finally {
      setDeleting(false);
    }
  };

  return (
    <div className="max-w-4xl mx-auto">
      {/* Page header */}
      <div className="mb-8">
        <div className="flex items-center gap-4 mb-2">
          <div className="p-3 rounded-xl bg-gradient-to-r from-primary-500 to-primary-600 shadow-lg shadow-primary-500/25">
            <Settings className="w-6 h-6 text-white" />
          </div>
          <div>
            <h1 className="text-2xl font-bold text-slate-800 dark:text-white">系统设置</h1>
            <p className="text-slate-500 dark:text-slate-400 mt-0.5 text-sm">
              四类模型各自可配置多个接入点，同一时间只启用一个；未配置的类别在相关功能里会提示先去设置。
            </p>
          </div>
        </div>
      </div>

      {/* 内联错误条：设置页的 CRUD 失败只在这里定位，不再走页面内 toast */}
      <AnimatePresence>
        {pageError && (
          <motion.div
            initial={{ opacity: 0, y: -6 }}
            animate={{ opacity: 1, y: 0 }}
            exit={{ opacity: 0, y: -6 }}
            className="mb-4 flex items-start gap-3 rounded-xl border border-red-200 bg-red-50
              px-4 py-3 text-sm text-red-600 dark:border-red-800/60 dark:bg-red-900/20 dark:text-red-300"
          >
            <span className="min-w-0 flex-1">{pageError}</span>
            <button
              type="button"
              aria-label="关闭提示"
              onClick={() => setPageError(null)}
              className="rounded-lg p-1 hover:bg-red-100 dark:hover:bg-red-900/40"
            >
              <X className="h-4 w-4" />
            </button>
          </motion.div>
        )}
      </AnimatePresence>

      {/* Loading state */}
      {loading ? (
        <div className="flex items-center justify-center py-20">
          <Loader2 className="w-8 h-8 text-primary-500 animate-spin" />
        </div>
      ) : (
        <AnimatePresence mode="wait">
          <motion.div
            key="groups"
            initial={{ opacity: 0, y: 10 }}
            animate={{ opacity: 1, y: 0 }}
            exit={{ opacity: 0, y: -10 }}
            transition={{ duration: 0.15 }}
            className="space-y-5"
          >
            {KIND_ORDER.map((kind) => (
              <div
                key={kind}
                id={`group-${kind.toLowerCase()}`}
                className={kind === focusKind ? 'rounded-xl ring-2 ring-primary-400 ring-offset-2' : ''}
              >
                <ProviderGroup
                  kind={kind}
                  items={configs.filter((item) => item.kind === kind)}
                  onActivate={handleGroupActivate}
                  onEdit={(item) => setModal({ kind, editing: item })}
                  onDelete={(item) => {
                    setPageError(null);
                    setPendingDelete(item);
                  }}
                  onTest={handleTest}
                  testingId={testingId}
                  activatingId={activatingId}
                />
                <button
                  type="button"
                  onClick={() => setModal({ kind, editing: null })}
                  className="mt-2 inline-flex items-center gap-1.5 text-sm font-medium
                    text-primary-600 hover:text-primary-700 dark:text-primary-300 dark:hover:text-primary-200"
                >
                  <Plus className="h-4 w-4" />
                  新建{KIND_LABELS[kind]}接入点
                </button>
              </div>
            ))}
          </motion.div>
        </AnimatePresence>
      )}

      {modal && (
        <ProviderFormModal
          key={`${modal.kind}-${modal.editing?.id ?? 'new'}`}
          kind={modal.kind}
          vendors={vendors}
          editing={modal.editing}
          onSubmit={handleSubmit}
          onClose={() => setModal(null)}
        />
      )}

      {/* 停用确认：与删除框同款内联确认，防止误点启用徽标把整类立刻打成未配置 */}
      <AnimatePresence>
        {pendingDeactivate && (
          <>
            <motion.div
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              onClick={() => { if (activatingId !== null) return; setPendingDeactivate(null); }}
              className="fixed inset-0 bg-black/50 backdrop-blur-sm z-50"
            />
            <div className="fixed inset-0 z-50 flex items-center justify-center p-4">
              <motion.div
                initial={{ opacity: 0, scale: 0.95, y: 20 }}
                animate={{ opacity: 1, scale: 1, y: 0 }}
                exit={{ opacity: 0, scale: 0.95, y: 20 }}
                onClick={(e) => e.stopPropagation()}
                className="bg-white dark:bg-slate-800 rounded-2xl shadow-2xl max-w-md w-full p-6"
              >
                <h3 className="text-xl font-bold text-slate-900 dark:text-white mb-4">
                  停用{KIND_LABELS[pendingDeactivate.kind]}服务
                </h3>
                <p className="text-slate-600 dark:text-slate-300 mb-6">
                  确定要停用当前启用的接入点 &ldquo;{pendingDeactivate.item.name}&rdquo; 吗？
                  停用后{KIND_LABELS[pendingDeactivate.kind]}服务会立刻回到未配置状态，相关功能会提示先去设置。
                </p>
                {/* 遮罩盖住页面级错误条，停用失败的文案必须写进框内，否则只剩 spinner 停住 */}
                {pageError && (
                  <p role="alert" className="mb-4 rounded-lg bg-red-50 px-3 py-2 text-xs text-red-600
                    dark:bg-red-900/30 dark:text-red-300">
                    {pageError}
                  </p>
                )}
                <div className="flex gap-3 justify-end">
                  <motion.button
                    onClick={() => setPendingDeactivate(null)}
                    disabled={activatingId !== null}
                    className="px-5 py-2.5 border border-slate-200 dark:border-slate-600
                      text-slate-600 dark:text-slate-300 rounded-xl font-medium text-sm
                      hover:bg-slate-50 dark:hover:bg-slate-700 transition-all
                      disabled:opacity-50 disabled:cursor-not-allowed"
                    whileHover={{ scale: 1.02 }}
                    whileTap={{ scale: 0.98 }}
                  >
                    取消
                  </motion.button>
                  <motion.button
                    onClick={handleConfirmDeactivate}
                    disabled={activatingId !== null}
                    className="px-5 py-2.5 text-white rounded-xl font-semibold text-sm
                      bg-slate-900 dark:bg-primary-600 transition-all
                      disabled:opacity-50 disabled:cursor-not-allowed"
                    whileHover={{ scale: 1.02 }}
                    whileTap={{ scale: 0.98 }}
                  >
                    {activatingId === 'all' ? (
                      <span className="flex items-center gap-2">
                        <Loader2 className="w-4 h-4 animate-spin" />
                        停用中...
                      </span>
                    ) : (
                      '确定停用'
                    )}
                  </motion.button>
                </div>
              </motion.div>
            </div>
          </>
        )}
      </AnimatePresence>

      {/* Delete confirmation dialog */}
      <AnimatePresence>
        {pendingDelete && (
          <>
            <motion.div
              initial={{ opacity: 0 }}
              animate={{ opacity: 1 }}
              exit={{ opacity: 0 }}
              onClick={() => { if (deleting) return; setPendingDelete(null); }}
              className="fixed inset-0 bg-black/50 backdrop-blur-sm z-50"
            />
            <div className="fixed inset-0 z-50 flex items-center justify-center p-4">
              <motion.div
                initial={{ opacity: 0, scale: 0.95, y: 20 }}
                animate={{ opacity: 1, scale: 1, y: 0 }}
                exit={{ opacity: 0, scale: 0.95, y: 20 }}
                onClick={(e) => e.stopPropagation()}
                className="bg-white dark:bg-slate-800 rounded-2xl shadow-2xl max-w-md w-full p-6"
              >
                <h3 className="text-xl font-bold text-slate-900 dark:text-white mb-4">
                  删除{KIND_LABELS[pendingDelete.kind]}接入点
                </h3>
                <p className="text-slate-600 dark:text-slate-300 mb-6">
                  确定要删除接入点 &ldquo;{pendingDelete.name}&rdquo; 吗？删除后无法恢复。
                  若它是当前启用项，{KIND_LABELS[pendingDelete.kind]}服务会立刻回到未配置状态。
                </p>
                {/* 同停用框：删除失败的文案写进框内，避免遮罩挡住页面级错误条 */}
                {pageError && (
                  <p role="alert" className="mb-4 rounded-lg bg-red-50 px-3 py-2 text-xs text-red-600
                    dark:bg-red-900/30 dark:text-red-300">
                    {pageError}
                  </p>
                )}
                <div className="flex gap-3 justify-end">
                  <motion.button
                    onClick={() => setPendingDelete(null)}
                    disabled={deleting}
                    className="px-5 py-2.5 border border-slate-200 dark:border-slate-600
                      text-slate-600 dark:text-slate-300 rounded-xl font-medium text-sm
                      hover:bg-slate-50 dark:hover:bg-slate-700 transition-all
                      disabled:opacity-50 disabled:cursor-not-allowed"
                    whileHover={{ scale: 1.02 }}
                    whileTap={{ scale: 0.98 }}
                  >
                    取消
                  </motion.button>
                  <motion.button
                    onClick={handleConfirmDelete}
                    disabled={deleting}
                    className="px-5 py-2.5 text-white rounded-xl font-semibold text-sm
                      bg-gradient-to-r from-red-500 to-red-600
                      hover:from-red-600 hover:to-red-700
                      transition-all disabled:opacity-50 disabled:cursor-not-allowed"
                    whileHover={{ scale: 1.02 }}
                    whileTap={{ scale: 0.98 }}
                  >
                    {deleting ? (
                      <span className="flex items-center gap-2">
                        <Loader2 className="w-4 h-4 animate-spin" />
                        删除中...
                      </span>
                    ) : (
                      '确定删除'
                    )}
                  </motion.button>
                </div>
              </motion.div>
            </div>
          </>
        )}
      </AnimatePresence>
    </div>
  );
}
