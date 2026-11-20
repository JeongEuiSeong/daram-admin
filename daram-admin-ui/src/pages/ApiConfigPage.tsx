import React, { useEffect, useState } from 'react';
import { ApiDefinition, EnvironmentType, ExternalSystem } from '../types';
import { fetchDraft } from '../api/client';
import { Layers, Globe, Plus, Settings2, Shield } from 'lucide-react';

interface ApiConfigProps {
  projectKey: string;
  envType: EnvironmentType;
}

export const ApiConfigPage: React.FC<ApiConfigProps> = ({ projectKey, envType }) => {
  const [systems, setSystems] = useState<ExternalSystem[]>([]);
  const [selectedApi, setSelectedApi] = useState<ApiDefinition | null>(null);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    setLoading(true);
    fetchDraft(projectKey, envType)
      .then((draft) => {
        if (draft && typeof draft.contentJson === 'string') {
          try {
            const parsed = JSON.parse(draft.contentJson);
            setSystems(Array.isArray(parsed.externalSystems) ? parsed.externalSystems : []);
            if (parsed.externalSystems?.[0]?.apiGroups?.[0]?.apis?.[0]) {
              setSelectedApi(parsed.externalSystems[0].apiGroups[0].apis[0]);
            }
          } catch (err) {
            setSystems([]);
          }
        } else {
          setSystems([]);
        }
      })
      .catch(() => setSystems([]))
      .finally(() => setLoading(false));
  }, [projectKey, envType]);

  return (
    <div className="space-y-6">
      <div className="flex justify-between items-center">
        <div>
          <h2 className="text-xl font-bold text-slate-900">외부 시스템 & API 연동 계층 관리</h2>
          <p className="text-sm text-slate-500">
            External System → API Group → Individual API의 3단계 계층 구조 및 상속 설정을 관리합니다.
          </p>
        </div>
      </div>

      <div className="grid grid-cols-1 md:grid-cols-3 gap-6">
        {/* Left: Tree View */}
        <div className="bg-white rounded-xl border border-slate-200 p-4 shadow-sm h-[650px] overflow-y-auto">
          <h3 className="font-bold text-slate-800 text-sm mb-3 flex items-center gap-2">
            <Layers size={16} className="text-indigo-600" />
            연동 트리 (External Systems & APIs)
          </h3>

          {systems.length === 0 ? (
            <div className="text-xs text-slate-400 py-10 text-center">등록된 외부 시스템이 없습니다.</div>
          ) : (
            <div className="space-y-3">
              {systems.map((sys) => (
                <div key={sys.systemId} className="border border-slate-100 rounded-lg p-3 bg-slate-50/60">
                  <div className="flex items-center gap-2 font-semibold text-xs text-slate-800">
                    <Globe size={14} className="text-indigo-500" />
                    <span>{sys.name}</span>
                  </div>
                  <div className="text-[11px] text-slate-400 font-mono mt-0.5">{sys.baseUrl}</div>

                  <div className="mt-2 pl-3 border-l-2 border-indigo-200 space-y-2">
                    {sys.apiGroups?.map((group) => (
                      <div key={group.groupId}>
                        <div className="text-xs font-medium text-slate-600 py-1">{group.name}</div>
                        <div className="pl-2 space-y-1">
                          {group.apis?.map((api) => {
                            const isSelected = selectedApi?.apiId === api.apiId;
                            return (
                              <button
                                key={api.apiId}
                                onClick={() => setSelectedApi(api)}
                                className={`w-full text-left px-2 py-1.5 rounded flex items-center justify-between text-xs transition-colors ${
                                  isSelected
                                    ? 'bg-indigo-600 text-white font-medium'
                                    : 'text-slate-600 hover:bg-slate-200'
                                }`}
                              >
                                <span className="truncate">{api.name}</span>
                                <span
                                  className={`text-[10px] font-mono uppercase px-1 rounded ${
                                    isSelected
                                      ? 'bg-indigo-800 text-white'
                                      : 'bg-slate-200 text-slate-700'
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
              ))}
            </div>
          )}
        </div>

        {/* Right: API Details */}
        <div className="md:col-span-2 bg-white rounded-xl border border-slate-200 p-6 shadow-sm h-[650px] overflow-y-auto">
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
                <span
                  className={`text-xs px-2 py-1 rounded-full font-bold ${
                    selectedApi.enabled ? 'bg-emerald-50 text-emerald-600' : 'bg-slate-100 text-slate-400'
                  }`}
                >
                  {selectedApi.enabled ? 'ENABLED' : 'DISABLED'}
                </span>
              </div>

              {/* API Properties Grid */}
              <div className="grid grid-cols-2 gap-4 text-xs">
                <div className="bg-slate-50 p-3 rounded-lg border border-slate-100">
                  <span className="text-slate-400 font-medium">API 식별자:</span>
                  <p className="font-mono font-semibold text-slate-800 mt-0.5">{selectedApi.apiId}</p>
                </div>
                <div className="bg-slate-50 p-3 rounded-lg border border-slate-100">
                  <span className="text-slate-400 font-medium">인증 방식 (Auth):</span>
                  <p className="font-mono font-semibold text-slate-800 mt-0.5">
                    {selectedApi.authType || 'NO_AUTH (시스템 상속)'}
                  </p>
                </div>
                <div className="bg-slate-50 p-3 rounded-lg border border-slate-100">
                  <span className="text-slate-400 font-medium">멱등성 보장 (Idempotent):</span>
                  <p className="font-semibold text-slate-800 mt-0.5">
                    {selectedApi.isIdempotent ? 'YES (재시도 안전)' : 'NO (부작용 방어)'}
                  </p>
                </div>
                <div className="bg-slate-50 p-3 rounded-lg border border-slate-100">
                  <span className="text-slate-400 font-medium">시크릿 참조 (Secret Ref):</span>
                  <p className="font-mono font-semibold text-slate-800 mt-0.5">
                    {selectedApi.secretRefId || 'None'}
                  </p>
                </div>
              </div>

              {/* Resilience Configuration Box */}
              <div className="border border-slate-200 rounded-lg p-4 bg-slate-50/50">
                <h4 className="font-bold text-xs text-slate-800 flex items-center gap-2 mb-3">
                  <Settings2 size={16} className="text-indigo-600" />
                  장애 대응 (Resilience4j) 적용 값
                </h4>
                <div className="grid grid-cols-3 gap-3 text-xs">
                  <div>
                    <span className="text-slate-500">Connection Timeout:</span>
                    <p className="font-mono font-bold text-slate-800">
                      {selectedApi.resilienceConfig?.connectionTimeoutMs || 3000} ms
                    </p>
                  </div>
                  <div>
                    <span className="text-slate-500">Read Timeout:</span>
                    <p className="font-mono font-bold text-slate-800">
                      {selectedApi.resilienceConfig?.readTimeoutMs || 5000} ms
                    </p>
                  </div>
                  <div>
                    <span className="text-slate-500">Max Retry:</span>
                    <p className="font-mono font-bold text-slate-800">
                      {selectedApi.resilienceConfig?.maxRetryAttempts || 3} 회
                    </p>
                  </div>
                  <div>
                    <span className="text-slate-500">Circuit Breaker:</span>
                    <p className="font-mono font-bold text-emerald-600">
                      {selectedApi.resilienceConfig?.circuitBreakerEnabled !== false ? 'ENABLED' : 'DISABLED'}
                    </p>
                  </div>
                  <div>
                    <span className="text-slate-500">Rate Limit:</span>
                    <p className="font-mono font-bold text-slate-800">
                      {selectedApi.resilienceConfig?.rateLimitRps || 100} RPS
                    </p>
                  </div>
                </div>
              </div>
            </div>
          ) : (
            <div className="h-full flex items-center justify-center text-sm text-slate-400">
              좌측 트리에서 조회할 API를 선택하세요.
            </div>
          )}
        </div>
      </div>
    </div>
  );
};
