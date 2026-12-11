import React from 'react';
import { EnvironmentType, PolicyUsageResponse } from '../types';
import { clientPolicyState } from '../utils/policyUsage';

interface PolicyUsagePanelProps {
  envType: EnvironmentType;
  /** null이면 아직 로딩 중이거나 실패 */
  usage: PolicyUsageResponse | null;
  failed: boolean;
}

export const PolicyUsagePanel: React.FC<PolicyUsagePanelProps> = ({ envType, usage, failed }) => (
  <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
    <div className="px-6 py-3 bg-slate-50 border-b border-slate-200 flex items-center justify-between">
      <h3 className="text-sm font-bold text-slate-900">서비스가 기대하는 정책</h3>
      {usage && (
        <span className="text-[11px] font-mono text-slate-500">
          {envType} · {usage.snapshotVersion == null ? '스냅샷 없음' : `스냅샷 v${usage.snapshotVersion}`}
        </span>
      )}
    </div>
    <div className="px-6 py-3 text-xs text-slate-700 space-y-2">
      {failed ? (
        <p className="text-slate-400">서비스 정책 사용 현황을 불러오지 못했습니다</p>
      ) : !usage ? (
        <p className="text-slate-400">불러오는 중...</p>
      ) : usage.clients.length === 0 ? (
        <p className="text-slate-400">최근 5분 내 하트비트를 보낸 서비스가 없습니다</p>
      ) : (
        usage.clients.map((c) => {
          const state = clientPolicyState(c);
          return (
            <div key={c.clientName} className="flex flex-wrap items-baseline gap-x-4 gap-y-1">
              <span className="font-mono font-bold text-slate-900 min-w-[8rem]">{c.clientName}</span>
              {state === 'OK' && (
                <span className="text-emerald-700">정상 (선언 {c.declaredKeys.length})</span>
              )}
              {state === 'UNKNOWN' && (
                <span className="text-slate-400">알 수 없음 (구 SDK 또는 보고 없음)</span>
              )}
              {state === 'ISSUES' && (
                <>
                  {c.missingKeys.length > 0 && (
                    <span className="text-amber-700">
                      ⚠ 다람에 없음 {c.missingKeys.length}: <span className="font-mono">{c.missingKeys.join(', ')}</span>
                    </span>
                  )}
                  {c.fallbackKeys.length > 0 && (
                    <span className="text-amber-700">
                      ⚠ 값 오류로 기본값 {c.fallbackKeys.length}: <span className="font-mono">{c.fallbackKeys.join(', ')}</span>
                    </span>
                  )}
                </>
              )}
            </div>
          );
        })
      )}
    </div>
  </div>
);
