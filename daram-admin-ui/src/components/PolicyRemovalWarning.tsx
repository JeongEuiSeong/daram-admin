import React, { useEffect, useState } from 'react';
import { AlertTriangle } from 'lucide-react';
import { EnvironmentType, PolicyUsageResponse } from '../types';
import { fetchPolicyUsage } from '../api/client';
import { computeDraftPolicyWarnings } from '../utils/policyUsage';

interface Props {
  projectKey: string;
  envType: EnvironmentType;
  publishedJson: string | null;
  draftJson: string;
}

type UsageState =
  | { state: 'loading' }
  | { state: 'ready'; usage: PolicyUsageResponse }
  | { state: 'error' };

/** 배포를 막지 않는 경고: 라이브 서비스가 선언했지만 작성 중 변경에 없는 운영 설정값 목록. */
export const PolicyRemovalWarning: React.FC<Props> = ({ projectKey, envType, publishedJson, draftJson }) => {
  const [usage, setUsage] = useState<UsageState>({ state: 'loading' });

  useEffect(() => {
    let cancelled = false;
    setUsage({ state: 'loading' });
    fetchPolicyUsage(projectKey, envType)
      .then((u) => !cancelled && setUsage({ state: 'ready', usage: u }))
      .catch(() => !cancelled && setUsage({ state: 'error' }));
    return () => {
      cancelled = true;
    };
  }, [projectKey, envType]);

  if (usage.state === 'loading') return null;
  if (usage.state === 'error') {
    return <p className="text-[13px] text-slate-500">연결된 서비스의 운영 설정값 사용 현황을 불러오지 못했습니다</p>;
  }

  const warnings = computeDraftPolicyWarnings(usage.usage, publishedJson, draftJson);
  if (warnings.length === 0) return null;

  return (
    <div className="p-3 rounded-lg border border-amber-200 bg-amber-50 text-[13px] text-amber-800 space-y-1.5">
      <p className="font-semibold flex items-center gap-1.5">
        <AlertTriangle size={14} className="shrink-0" />
        이 배포 후 연결된 서비스가 사용하는 운영 설정값이 없어집니다 (배포는 가능합니다)
      </p>
      <ul className="space-y-0.5 font-mono">
        {warnings.map((w) => (
          <li key={`${w.clientName}:${w.policyKey}`}>
            · {w.clientName}: {w.policyKey} &nbsp;←&nbsp;
            {w.kind === 'REMOVED_BY_DRAFT' ? '이번 변경으로 삭제' : '이미 다람에 없음'}
          </li>
        ))}
      </ul>
      <p>삭제된 운영 설정값은 해당 서비스에서 코드에 정해진 기본값으로 동작합니다.</p>
    </div>
  );
};
