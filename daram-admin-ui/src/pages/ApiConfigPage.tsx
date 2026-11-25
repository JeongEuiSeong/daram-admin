import React, { useEffect, useState } from 'react';
import { ApiDefinition, EnvironmentType, ExternalSystem, ConfigurationSnapshot, ApiGroup } from '../types';
import { fetchDraft, saveDraft } from '../api/client';
import {
  Layers,
  Globe,
  Plus,
  Settings2,
  Shield,
  ShieldAlert,
  Edit2,
  Trash2,
  Check,
  AlertTriangle,
  X,
  Save,
} from 'lucide-react';

interface ApiConfigProps {
  projectKey: string;
  envType: EnvironmentType;
  canWrite: boolean;
  operator: string;
}

export const ApiConfigPage: React.FC<ApiConfigProps> = ({
  projectKey,
  envType,
  canWrite,
  operator,
}) => {
  const [snapshot, setSnapshot] = useState<ConfigurationSnapshot | null>(null);
  const [systems, setSystems] = useState<ExternalSystem[]>([]);
  const [selectedApi, setSelectedApi] = useState<ApiDefinition | null>(null);
  const [selectedSystemId, setSelectedSystemId] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [actionMsg, setActionMsg] = useState<{ type: 'success' | 'error'; text: string } | null>(null);

  // Edit Form State (for Right Panel)
  const [editApiName, setEditApiName] = useState('');
  const [editApiPath, setEditApiPath] = useState('');
  const [editHttpMethod, setEditHttpMethod] = useState('POST');
  const [editIsIdempotent, setEditIsIdempotent] = useState(false);
  const [editEnabled, setEditEnabled] = useState(true);
  const [editConnTimeout, setEditConnTimeout] = useState(3000);
  const [editReadTimeout, setEditReadTimeout] = useState(5000);
  const [editMaxRetry, setEditMaxRetry] = useState(3);
  const [editCircuitBreaker, setEditCircuitBreaker] = useState(true);
  const [editRateLimit, setEditRateLimit] = useState(100);

  // Modal State for New System
  const [showSystemModal, setShowSystemModal] = useState(false);
  const [newSysId, setNewSysId] = useState('');
  const [newSysName, setNewSysName] = useState('');
  const [newSysBaseUrl, setNewSysBaseUrl] = useState('');
  const [newSysDesc, setNewSysDesc] = useState('');
  const [newSysAuth, setNewSysAuth] = useState('API_KEY');

  // Modal State for New API
  const [showApiModal, setShowApiModal] = useState(false);
  const [targetSysId, setTargetSysId] = useState('');
  const [newApiId, setNewApiId] = useState('');
  const [newApiName, setNewApiName] = useState('');
  const [newApiPath, setNewApiPath] = useState('');
  const [newApiMethod, setNewApiMethod] = useState('POST');
  const [newApiIdempotent, setNewApiIdempotent] = useState(false);

  const loadData = async () => {
    setLoading(true);
    try {
      const draft = await fetchDraft(projectKey, envType);
      if (draft && typeof draft.contentJson === 'string') {
        const parsed: ConfigurationSnapshot = JSON.parse(draft.contentJson);
        setSnapshot(parsed);
        const sysList = Array.isArray(parsed.externalSystems) ? parsed.externalSystems : [];
        setSystems(sysList);
        if (sysList.length > 0 && sysList[0].apiGroups?.[0]?.apis?.[0]) {
          const firstApi = sysList[0].apiGroups[0].apis[0];
          selectApi(firstApi, sysList[0].systemId);
        }
      } else {
        setSnapshot(null);
        setSystems([]);
        setSelectedApi(null);
      }
    } catch (err) {
      setSystems([]);
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadData();
  }, [projectKey, envType]);

  const selectApi = (api: ApiDefinition, sysId: string) => {
    setSelectedApi(api);
    setSelectedSystemId(sysId);
    setEditApiName(api.name || '');
    setEditApiPath(api.path || '');
    setEditHttpMethod(api.httpMethod || 'POST');
    setEditIsIdempotent(Boolean(api.isIdempotent));
    setEditEnabled(api.enabled !== false);
    setEditConnTimeout(api.resilienceConfig?.connectionTimeoutMs ?? 3000);
    setEditReadTimeout(api.resilienceConfig?.readTimeoutMs ?? 5000);
    setEditMaxRetry(api.resilienceConfig?.maxRetryAttempts ?? 3);
    setEditCircuitBreaker(api.resilienceConfig?.circuitBreakerEnabled !== false);
    setEditRateLimit(api.resilienceConfig?.rateLimitRps ?? 100);
  };

  const saveUpdatedSystems = async (updatedSystems: ExternalSystem[], successMessage: string) => {
    if (!canWrite) {
      setActionMsg({ type: 'error', text: '수정 권한이 없습니다. (읽기 전용 그룹)' });
      return;
    }
    setActionMsg(null);
    try {
      const currentSnap: ConfigurationSnapshot = snapshot || {
        projectId: projectKey,
        environment: envType,
        externalSystems: [],
        featureFlags: [],
        systemPolicies: [],
      };
      const newSnap: ConfigurationSnapshot = {
        ...currentSnap,
        externalSystems: updatedSystems,
      };
      await saveDraft(projectKey, envType, newSnap, operator);
      setSnapshot(newSnap);
      setSystems(updatedSystems);
      setActionMsg({ type: 'success', text: successMessage });
    } catch (err: any) {
      setActionMsg({ type: 'error', text: '저장 실패: ' + (err.message || err) });
    }
  };

  // Add External System
  const handleCreateSystem = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canWrite) return;

    if (systems.some((s) => s.systemId === newSysId.trim())) {
      setActionMsg({ type: 'error', text: `이미 존재하는 시스템 ID('${newSysId}')입니다.` });
      return;
    }

    const newSys: ExternalSystem = {
      systemId: newSysId.trim(),
      name: newSysName.trim(),
      description: newSysDesc.trim(),
      baseUrl: newSysBaseUrl.trim(),
      authType: newSysAuth,
      apiGroups: [
        {
          groupId: 'default',
          name: '기본 API 그룹',
          apis: [],
        },
      ],
    };

    const updated = [...systems, newSys];
    await saveUpdatedSystems(updated, `새 외부 시스템 '${newSys.name}'이 등록되었습니다.`);
    setShowSystemModal(false);
    setNewSysId('');
    setNewSysName('');
    setNewSysBaseUrl('');
    setNewSysDesc('');
  };

  // Add API Definition
  const handleCreateApi = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canWrite) return;

    const sys = systems.find((s) => s.systemId === targetSysId);
    if (!sys) {
      setActionMsg({ type: 'error', text: '대상 시스템을 선택해주세요.' });
      return;
    }

    const newApi: ApiDefinition = {
      apiId: newApiId.trim(),
      name: newApiName.trim(),
      httpMethod: newApiMethod,
      path: newApiPath.trim(),
      isIdempotent: newApiIdempotent,
      enabled: true,
      resilienceConfig: {
        connectionTimeoutMs: 3000,
        readTimeoutMs: 5000,
        maxRetryAttempts: 3,
        circuitBreakerEnabled: true,
        rateLimitRps: 100,
      },
    };

    const updatedSystems = systems.map((s) => {
      if (s.systemId !== targetSysId) return s;
      const groups = s.apiGroups && s.apiGroups.length > 0 ? [...s.apiGroups] : [{ groupId: 'default', name: '기본 API 그룹', apis: [] }];
      groups[0] = {
        ...groups[0],
        apis: [...(groups[0].apis || []), newApi],
      };
      return { ...s, apiGroups: groups };
    });

    await saveUpdatedSystems(updatedSystems, `새 API '${newApi.name}'이 등록되었습니다.`);
    setShowApiModal(false);
    selectApi(newApi, targetSysId);
    setNewApiId('');
    setNewApiName('');
    setNewApiPath('');
  };

  // Save Edit of Currently Selected API
  const handleSaveApiEdit = async () => {
    if (!canWrite || !selectedApi || !selectedSystemId) return;

    const updatedSystems = systems.map((s) => {
      if (s.systemId !== selectedSystemId) return s;
      const newGroups = (s.apiGroups || []).map((g) => ({
        ...g,
        apis: (g.apis || []).map((a) => {
          if (a.apiId !== selectedApi.apiId) return a;
          return {
            ...a,
            name: editApiName,
            path: editApiPath,
            httpMethod: editHttpMethod,
            isIdempotent: editIsIdempotent,
            enabled: editEnabled,
            resilienceConfig: {
              ...a.resilienceConfig,
              connectionTimeoutMs: Number(editConnTimeout),
              readTimeoutMs: Number(editReadTimeout),
              maxRetryAttempts: Number(editMaxRetry),
              circuitBreakerEnabled: editCircuitBreaker,
              rateLimitRps: Number(editRateLimit),
            },
          };
        }),
      }));
      return { ...s, apiGroups: newGroups };
    });

    const updatedSelectedApi: ApiDefinition = {
      ...selectedApi,
      name: editApiName,
      path: editApiPath,
      httpMethod: editHttpMethod,
      isIdempotent: editIsIdempotent,
      enabled: editEnabled,
      resilienceConfig: {
        connectionTimeoutMs: Number(editConnTimeout),
        readTimeoutMs: Number(editReadTimeout),
        maxRetryAttempts: Number(editMaxRetry),
        circuitBreakerEnabled: editCircuitBreaker,
        rateLimitRps: Number(editRateLimit),
      },
    };

    await saveUpdatedSystems(updatedSystems, `'${editApiName}' API 설정이 성공적으로 저장되었습니다.`);
    setSelectedApi(updatedSelectedApi);
  };

  // Delete API
  const handleDeleteApi = async (apiId: string) => {
    if (!canWrite || !selectedSystemId) return;
    if (!window.confirm(`정말로 API '${apiId}'를 삭제하시겠습니까?`)) return;

    const updatedSystems = systems.map((s) => {
      if (s.systemId !== selectedSystemId) return s;
      const newGroups = (s.apiGroups || []).map((g) => ({
        ...g,
        apis: (g.apis || []).filter((a) => a.apiId !== apiId),
      }));
      return { ...s, apiGroups: newGroups };
    });

    await saveUpdatedSystems(updatedSystems, `API '${apiId}'가 삭제되었습니다.`);
    setSelectedApi(null);
  };

  // Delete System
  const handleDeleteSystem = async (sysId: string) => {
    if (!canWrite) return;
    if (!window.confirm(`정말로 외부 시스템 '${sysId}' 및 하위 모든 API를 삭제하시겠습니까?`)) return;

    const updated = systems.filter((s) => s.systemId !== sysId);
    await saveUpdatedSystems(updated, `외부 시스템 '${sysId}'가 삭제되었습니다.`);
    setSelectedApi(null);
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h2 className="text-xl font-bold text-slate-900 flex items-center gap-2">
            <Layers size={20} className="text-indigo-600" />
            외부 시스템 & API 연동 계층 관리
          </h2>
          <p className="text-sm text-slate-500">
            External System → API Group → Individual API의 3단계 계층 구조 및 장애 격리 정책을 관리합니다.
          </p>
        </div>

        <div className="flex items-center gap-2">
          {!canWrite ? (
            <span className="px-3 py-1.5 rounded-lg bg-amber-50 border border-amber-200 text-amber-800 text-xs font-semibold flex items-center gap-1.5 shadow-sm">
              <ShieldAlert size={14} className="text-amber-600" />
              읽기 전용 모드 (수정 권한 없음)
            </span>
          ) : (
            <div className="flex items-center gap-2">
              <button
                onClick={() => setShowSystemModal(true)}
                className="px-3 py-2 bg-slate-100 hover:bg-slate-200 text-slate-800 rounded-lg text-xs font-bold flex items-center gap-1.5 shadow-sm transition-all"
              >
                <Plus size={14} />
                새 시스템 등록
              </button>
              <button
                onClick={() => {
                  setTargetSysId(systems[0]?.systemId || '');
                  setShowApiModal(true);
                }}
                disabled={systems.length === 0}
                className="px-4 py-2 bg-indigo-600 hover:bg-indigo-700 text-white rounded-lg text-xs font-bold flex items-center gap-1.5 shadow-sm transition-all disabled:opacity-50"
              >
                <Plus size={14} />
                새 API 엔드포인트 등록
              </button>
            </div>
          )}
        </div>
      </div>

      {actionMsg && (
        <div
          className={`p-4 rounded-xl flex items-center justify-between text-xs font-medium border ${
            actionMsg.type === 'success'
              ? 'bg-emerald-50 text-emerald-800 border-emerald-200'
              : 'bg-rose-50 text-rose-800 border-rose-200'
          }`}
        >
          <div className="flex items-center gap-2">
            {actionMsg.type === 'success' ? <Check size={16} /> : <AlertTriangle size={16} />}
            <span>{actionMsg.text}</span>
          </div>
          <button onClick={() => setActionMsg(null)} className="text-slate-400 hover:text-slate-600">
            <X size={14} />
          </button>
        </div>
      )}

      <div className="grid grid-cols-1 md:grid-cols-3 gap-6">
        {/* Left: Tree View */}
        <div className="bg-white rounded-xl border border-slate-200 p-4 shadow-sm h-[720px] flex flex-col">
          <div className="flex justify-between items-center mb-3 pb-2 border-b border-slate-100">
            <h3 className="font-bold text-slate-800 text-sm flex items-center gap-2">
              <Layers size={16} className="text-indigo-600" />
              연동 트리 (Systems & APIs)
            </h3>
            <span className="text-[11px] font-mono text-slate-400">{systems.length}개 시스템</span>
          </div>

          <div className="flex-1 overflow-y-auto space-y-3 pr-1">
            {loading ? (
              <div className="text-xs text-slate-400 py-10 text-center">불러오는 중...</div>
            ) : systems.length === 0 ? (
              <div className="text-xs text-slate-400 py-10 text-center">등록된 외부 시스템이 없습니다.</div>
            ) : (
              systems.map((sys) => (
                <div key={sys.systemId} className="border border-slate-100 rounded-lg p-3 bg-slate-50/60 space-y-2">
                  <div className="flex items-center justify-between">
                    <div className="flex items-center gap-2 font-semibold text-xs text-slate-800">
                      <Globe size={14} className="text-indigo-500" />
                      <span>{sys.name}</span>
                    </div>
                    {canWrite && (
                      <button
                        onClick={() => handleDeleteSystem(sys.systemId)}
                        className="text-slate-400 hover:text-rose-600 p-1 rounded"
                        title="시스템 삭제"
                      >
                        <Trash2 size={12} />
                      </button>
                    )}
                  </div>
                  <div className="text-[11px] text-slate-400 font-mono">{sys.baseUrl}</div>

                  <div className="pl-3 border-l-2 border-indigo-200 space-y-2 pt-1">
                    {sys.apiGroups?.map((group) => (
                      <div key={group.groupId}>
                        <div className="text-[11px] font-bold text-slate-500 py-0.5">{group.name}</div>
                        <div className="pl-1 space-y-1 mt-1">
                          {group.apis?.map((api) => {
                            const isSelected = selectedApi?.apiId === api.apiId;
                            return (
                              <button
                                key={api.apiId}
                                onClick={() => selectApi(api, sys.systemId)}
                                className={`w-full text-left px-2 py-1.5 rounded flex items-center justify-between text-xs transition-colors ${
                                  isSelected
                                    ? 'bg-indigo-600 text-white font-medium shadow-sm'
                                    : 'text-slate-600 hover:bg-slate-200'
                                }`}
                              >
                                <span className="truncate max-w-[130px]">{api.name}</span>
                                <span
                                  className={`text-[9px] font-mono uppercase px-1 rounded font-bold ${
                                    isSelected ? 'bg-indigo-800 text-white' : 'bg-slate-200 text-slate-700'
                                  }`}
                                >
                                  {api.httpMethod}
                                </span>
                              </button>
                            );
                          })}
                        </div>
                      </div>
                    ))}
                  </div>
                </div>
              ))
            )}
          </div>
        </div>

        {/* Right: API Details & Editable Panel */}
        <div className="md:col-span-2 bg-white rounded-xl border border-slate-200 p-6 shadow-sm h-[720px] overflow-y-auto flex flex-col justify-between">
          {selectedApi ? (
            <div className="space-y-5">
              <div className="flex justify-between items-start pb-4 border-b border-slate-100">
                <div>
                  <div className="flex items-center gap-3">
                    <span className="font-mono text-xs font-bold uppercase bg-indigo-100 text-indigo-700 px-2 py-0.5 rounded">
                      {selectedApi.httpMethod}
                    </span>
                    <h3 className="font-bold text-slate-900 text-lg">{selectedApi.name}</h3>
                  </div>
                  <p className="font-mono text-xs text-slate-500 mt-1">{selectedApi.path}</p>
                </div>

                <div className="flex items-center gap-2">
                  <span
                    className={`text-xs px-2.5 py-1 rounded-full font-bold ${
                      selectedApi.enabled ? 'bg-emerald-50 text-emerald-600' : 'bg-slate-100 text-slate-400'
                    }`}
                  >
                    {selectedApi.enabled ? 'ENABLED' : 'DISABLED'}
                  </span>
                  {canWrite && (
                    <button
                      onClick={() => handleDeleteApi(selectedApi.apiId)}
                      className="p-1.5 text-slate-400 hover:text-rose-600 hover:bg-rose-50 rounded-lg transition-colors"
                      title="API 삭제"
                    >
                      <Trash2 size={16} />
                    </button>
                  )}
                </div>
              </div>

              {/* Editable Fields for Authorized Users */}
              <div className="space-y-4">
                <h4 className="font-bold text-xs text-slate-800 uppercase tracking-wider flex items-center gap-2">
                  <Edit2 size={14} className="text-indigo-600" />
                  API 엔드포인트 속성 설정 {canWrite ? '(수정 가능)' : '(읽기 전용)'}
                </h4>

                <div className="grid grid-cols-2 gap-4 text-xs">
                  <div>
                    <label className="block text-slate-500 font-medium mb-1">API 이름</label>
                    <input
                      type="text"
                      disabled={!canWrite}
                      value={editApiName}
                      onChange={(e) => setEditApiName(e.target.value)}
                      className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-lg text-slate-900 font-medium focus:outline-none focus:ring-2 focus:ring-indigo-500 disabled:opacity-60"
                    />
                  </div>
                  <div>
                    <label className="block text-slate-500 font-medium mb-1">엔드포인트 경로 (Path)</label>
                    <input
                      type="text"
                      disabled={!canWrite}
                      value={editApiPath}
                      onChange={(e) => setEditApiPath(e.target.value)}
                      className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-lg font-mono text-slate-900 font-medium focus:outline-none focus:ring-2 focus:ring-indigo-500 disabled:opacity-60"
                    />
                  </div>
                  <div>
                    <label className="block text-slate-500 font-medium mb-1">HTTP Method</label>
                    <select
                      disabled={!canWrite}
                      value={editHttpMethod}
                      onChange={(e) => setEditHttpMethod(e.target.value)}
                      className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-lg font-mono font-bold text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500 disabled:opacity-60"
                    >
                      <option value="GET">GET</option>
                      <option value="POST">POST</option>
                      <option value="PUT">PUT</option>
                      <option value="DELETE">DELETE</option>
                    </select>
                  </div>
                  <div>
                    <label className="block text-slate-500 font-medium mb-1">멱등성 보장 (Idempotent)</label>
                    <select
                      disabled={!canWrite}
                      value={editIsIdempotent ? 'true' : 'false'}
                      onChange={(e) => setEditIsIdempotent(e.target.value === 'true')}
                      className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-lg font-semibold text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500 disabled:opacity-60"
                    >
                      <option value="true">YES (@Idempotent 가드 적용)</option>
                      <option value="false">NO (비멱등 요청)</option>
                    </select>
                  </div>
                </div>

                {/* Resilience Configuration Form */}
                <div className="border border-slate-200 rounded-xl p-4 bg-slate-50/50 space-y-3">
                  <h4 className="font-bold text-xs text-slate-800 flex items-center gap-2">
                    <Settings2 size={16} className="text-indigo-600" />
                    장애 격리 (Resilience4j) 세부 파라미터
                  </h4>
                  <div className="grid grid-cols-3 gap-3 text-xs">
                    <div>
                      <label className="block text-slate-500 mb-1">Connect Timeout (ms)</label>
                      <input
                        type="number"
                        disabled={!canWrite}
                        value={editConnTimeout}
                        onChange={(e) => setEditConnTimeout(Number(e.target.value))}
                        className="w-full px-2.5 py-1.5 bg-white border border-slate-200 rounded-lg font-mono font-bold text-slate-900 disabled:opacity-60"
                      />
                    </div>
                    <div>
                      <label className="block text-slate-500 mb-1">Read Timeout (ms)</label>
                      <input
                        type="number"
                        disabled={!canWrite}
                        value={editReadTimeout}
                        onChange={(e) => setEditReadTimeout(Number(e.target.value))}
                        className="w-full px-2.5 py-1.5 bg-white border border-slate-200 rounded-lg font-mono font-bold text-slate-900 disabled:opacity-60"
                      />
                    </div>
                    <div>
                      <label className="block text-slate-500 mb-1">최대 재시도 (회)</label>
                      <input
                        type="number"
                        disabled={!canWrite}
                        value={editMaxRetry}
                        onChange={(e) => setEditMaxRetry(Number(e.target.value))}
                        className="w-full px-2.5 py-1.5 bg-white border border-slate-200 rounded-lg font-mono font-bold text-slate-900 disabled:opacity-60"
                      />
                    </div>
                    <div>
                      <label className="block text-slate-500 mb-1">서킷 브레이커</label>
                      <select
                        disabled={!canWrite}
                        value={editCircuitBreaker ? 'true' : 'false'}
                        onChange={(e) => setEditCircuitBreaker(e.target.value === 'true')}
                        className="w-full px-2.5 py-1.5 bg-white border border-slate-200 rounded-lg font-semibold text-slate-900 disabled:opacity-60"
                      >
                        <option value="true">ENABLED (자동 차단)</option>
                        <option value="false">DISABLED</option>
                      </select>
                    </div>
                    <div>
                      <label className="block text-slate-500 mb-1">Rate Limit (RPS)</label>
                      <input
                        type="number"
                        disabled={!canWrite}
                        value={editRateLimit}
                        onChange={(e) => setEditRateLimit(Number(e.target.value))}
                        className="w-full px-2.5 py-1.5 bg-white border border-slate-200 rounded-lg font-mono font-bold text-slate-900 disabled:opacity-60"
                      />
                    </div>
                    <div>
                      <label className="block text-slate-500 mb-1">활성화 여부</label>
                      <select
                        disabled={!canWrite}
                        value={editEnabled ? 'true' : 'false'}
                        onChange={(e) => setEditEnabled(e.target.value === 'true')}
                        className="w-full px-2.5 py-1.5 bg-white border border-slate-200 rounded-lg font-semibold text-slate-900 disabled:opacity-60"
                      >
                        <option value="true">ACTIVE</option>
                        <option value="false">DISABLED</option>
                      </select>
                    </div>
                  </div>
                </div>
              </div>

              {canWrite && (
                <div className="pt-4 border-t border-slate-100 flex justify-end">
                  <button
                    onClick={handleSaveApiEdit}
                    className="px-5 py-2.5 bg-indigo-600 hover:bg-indigo-700 text-white rounded-xl text-xs font-bold flex items-center gap-2 shadow-lg shadow-indigo-600/30 transition-all"
                  >
                    <Save size={15} />
                    API 설정 변경사항 저장
                  </button>
                </div>
              )}
            </div>
          ) : (
            <div className="h-full flex items-center justify-center text-sm text-slate-400">
              좌측 트리에서 조회 또는 수정할 API를 선택하세요.
            </div>
          )}
        </div>
      </div>

      {/* Modal: New External System */}
      {showSystemModal && (
        <div className="fixed inset-0 bg-slate-900/40 backdrop-blur-sm flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-2xl max-w-md w-full p-6 shadow-2xl border border-slate-100 space-y-4 animate-in fade-in zoom-in-95">
            <div className="flex justify-between items-center pb-3 border-b border-slate-100">
              <h3 className="font-bold text-slate-900 text-base flex items-center gap-2">
                <Globe size={18} className="text-indigo-600" />
                새 외부 연동 시스템 등록
              </h3>
              <button onClick={() => setShowSystemModal(false)} className="text-slate-400 hover:text-slate-600 text-sm">
                ✕
              </button>
            </div>

            <form onSubmit={handleCreateSystem} className="space-y-4">
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">시스템 고유 ID *</label>
                <input
                  type="text"
                  required
                  value={newSysId}
                  onChange={(e) => setNewSysId(e.target.value)}
                  placeholder="예: partner-pg-gateway"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs font-mono text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">시스템 이름 *</label>
                <input
                  type="text"
                  required
                  value={newSysName}
                  onChange={(e) => setNewSysName(e.target.value)}
                  placeholder="예: 파트너 결제 PG사"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">Base URL *</label>
                <input
                  type="url"
                  required
                  value={newSysBaseUrl}
                  onChange={(e) => setNewSysBaseUrl(e.target.value)}
                  placeholder="예: https://api.partner-pg.com"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs font-mono text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">인증 방식 (Auth Type)</label>
                <select
                  value={newSysAuth}
                  onChange={(e) => setNewSysAuth(e.target.value)}
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs font-semibold text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                >
                  <option value="API_KEY">API_KEY</option>
                  <option value="BEARER_TOKEN">BEARER_TOKEN</option>
                  <option value="BASIC_AUTH">BASIC_AUTH</option>
                  <option value="NONE">NONE (공개 API)</option>
                </select>
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">설명</label>
                <input
                  type="text"
                  value={newSysDesc}
                  onChange={(e) => setNewSysDesc(e.target.value)}
                  placeholder="예: 신용카드 및 계좌이체 승인을 담당하는 PG 연계 시스템"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              <div className="pt-3 flex justify-end gap-2 border-t border-slate-100">
                <button
                  type="button"
                  onClick={() => setShowSystemModal(false)}
                  className="px-4 py-2 text-xs font-bold text-slate-600 hover:bg-slate-100 rounded-xl"
                >
                  취소
                </button>
                <button
                  type="submit"
                  className="px-4 py-2 bg-indigo-600 hover:bg-indigo-700 text-white rounded-xl text-xs font-bold shadow-lg shadow-indigo-600/30"
                >
                  시스템 등록
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* Modal: New API Definition */}
      {showApiModal && (
        <div className="fixed inset-0 bg-slate-900/40 backdrop-blur-sm flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-2xl max-w-lg w-full p-6 shadow-2xl border border-slate-100 space-y-4 animate-in fade-in zoom-in-95">
            <div className="flex justify-between items-center pb-3 border-b border-slate-100">
              <h3 className="font-bold text-slate-900 text-base flex items-center gap-2">
                <Plus size={18} className="text-indigo-600" />
                새 API 엔드포인트 정의 등록
              </h3>
              <button onClick={() => setShowApiModal(false)} className="text-slate-400 hover:text-slate-600 text-sm">
                ✕
              </button>
            </div>

            <form onSubmit={handleCreateApi} className="space-y-4">
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">소속 외부 시스템 *</label>
                <select
                  required
                  value={targetSysId}
                  onChange={(e) => setTargetSysId(e.target.value)}
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs font-semibold text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                >
                  {systems.map((s) => (
                    <option key={s.systemId} value={s.systemId}>
                      {s.name} ({s.systemId})
                    </option>
                  ))}
                </select>
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">API 고유 식별자 (API ID) *</label>
                <input
                  type="text"
                  required
                  value={newApiId}
                  onChange={(e) => setNewApiId(e.target.value)}
                  placeholder="예: cancel-charge"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs font-mono text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">API 명칭 *</label>
                <input
                  type="text"
                  required
                  value={newApiName}
                  onChange={(e) => setNewApiName(e.target.value)}
                  placeholder="예: 결제 승인 취소 API"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              <div className="grid grid-cols-3 gap-3">
                <div>
                  <label className="block text-xs font-bold text-slate-700 mb-1">HTTP Method</label>
                  <select
                    value={newApiMethod}
                    onChange={(e) => setNewApiMethod(e.target.value)}
                    className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs font-mono font-bold text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                  >
                    <option value="POST">POST</option>
                    <option value="GET">GET</option>
                    <option value="PUT">PUT</option>
                    <option value="DELETE">DELETE</option>
                  </select>
                </div>
                <div className="col-span-2">
                  <label className="block text-xs font-bold text-slate-700 mb-1">엔드포인트 경로 (Path) *</label>
                  <input
                    type="text"
                    required
                    value={newApiPath}
                    onChange={(e) => setNewApiPath(e.target.value)}
                    placeholder="예: /v1/payments/{paymentId}/cancel"
                    className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs font-mono text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                  />
                </div>
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">멱등성 여부</label>
                <label className="flex items-center gap-2 cursor-pointer mt-1">
                  <input
                    type="checkbox"
                    checked={newApiIdempotent}
                    onChange={(e) => setNewApiIdempotent(e.target.checked)}
                    className="rounded text-indigo-600 focus:ring-indigo-500 h-4 w-4"
                  />
                  <span className="text-xs text-slate-700">멱등키(@Idempotent)를 통한 중복 실행 방어 활성화</span>
                </label>
              </div>

              <div className="pt-3 flex justify-end gap-2 border-t border-slate-100">
                <button
                  type="button"
                  onClick={() => setShowApiModal(false)}
                  className="px-4 py-2 text-xs font-bold text-slate-600 hover:bg-slate-100 rounded-xl"
                >
                  취소
                </button>
                <button
                  type="submit"
                  className="px-4 py-2 bg-indigo-600 hover:bg-indigo-700 text-white rounded-xl text-xs font-bold shadow-lg shadow-indigo-600/30"
                >
                  API 등록
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
};
