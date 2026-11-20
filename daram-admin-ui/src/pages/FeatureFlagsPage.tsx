import React, { useEffect, useState } from 'react';
import { EnvironmentType, FeatureFlag } from '../types';
import { fetchDraft } from '../api/client';
import { Flag, Users, Percent, CheckCircle, XCircle } from 'lucide-react';

interface FeatureFlagsProps {
  projectKey: string;
  envType: EnvironmentType;
}

export const FeatureFlagsPage: React.FC<FeatureFlagsProps> = ({ projectKey, envType }) => {
  const [flags, setFlags] = useState<FeatureFlag[]>([]);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    setLoading(true);
    fetchDraft(projectKey, envType)
      .then((draft) => {
        if (draft && typeof draft.contentJson === 'string') {
          try {
            const parsed = JSON.parse(draft.contentJson);
            setFlags(Array.isArray(parsed.featureFlags) ? parsed.featureFlags : []);
          } catch (err) {
            setFlags([]);
          }
        } else {
          setFlags([]);
        }
      })
      .catch(() => setFlags([]))
      .finally(() => setLoading(false));
  }, [projectKey, envType]);

  return (
    <div className="space-y-6">
      <div>
        <h2 className="text-xl font-bold text-slate-900">Feature Flags 관리</h2>
        <p className="text-sm text-slate-500">
          점진적 롤아웃(Canary/Percent Rollout), 화이트리스트 사용자 타깃팅, 긴급 Kill-switch를 제공합니다.
        </p>
      </div>

      <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
        {flags.map((flag) => (
          <div key={flag.flagKey} className="bg-white rounded-xl border border-slate-200 p-6 shadow-sm space-y-4">
            <div className="flex justify-between items-start">
              <div>
                <div className="flex items-center gap-2">
                  <Flag size={16} className="text-indigo-600" />
                  <h3 className="font-bold text-slate-900 text-base">{flag.name}</h3>
                </div>
                <p className="font-mono text-xs text-slate-400 mt-0.5">{flag.flagKey}</p>
              </div>

              <span
                className={`text-xs px-2.5 py-1 rounded-full font-bold flex items-center gap-1 ${
                  flag.enabled ? 'bg-emerald-50 text-emerald-600' : 'bg-rose-50 text-rose-600'
                }`}
              >
                {flag.enabled ? <CheckCircle size={14} /> : <XCircle size={14} />}
                {flag.enabled ? 'ACTIVE' : 'KILL-SWITCHED'}
              </span>
            </div>

            {flag.description && <p className="text-xs text-slate-600">{flag.description}</p>}

            {/* Rollout Progress Bar */}
            <div className="space-y-1.5 pt-2">
              <div className="flex justify-between text-xs font-semibold">
                <span className="text-slate-500 flex items-center gap-1">
                  <Percent size={13} className="text-indigo-600" />
                  결정론적 롤아웃 비율:
                </span>
                <span className="text-indigo-600 font-bold">{flag.rolloutPercentage}%</span>
              </div>
              <div className="w-full bg-slate-100 rounded-full h-2.5 overflow-hidden">
                <div
                  className="bg-indigo-600 h-2.5 rounded-full transition-all duration-500"
                  style={{ width: `${flag.rolloutPercentage}%` }}
                />
              </div>
            </div>

            {/* Targeted Users */}
            <div className="pt-2 border-t border-slate-100">
              <span className="text-xs text-slate-500 font-medium flex items-center gap-1 mb-2">
                <Users size={13} className="text-slate-400" />
                지정된 화이트리스트 사용자 ({flag.targetedUserIds?.length || 0}명):
              </span>
              <div className="flex flex-wrap gap-1.5">
                {flag.targetedUserIds && flag.targetedUserIds.length > 0 ? (
                  flag.targetedUserIds.map((u) => (
                    <span key={u} className="bg-slate-100 text-slate-700 text-[11px] font-mono px-2 py-0.5 rounded">
                      {u}
                    </span>
                  ))
                ) : (
                  <span className="text-xs text-slate-400 italic">지정된 사용자 없음</span>
                )}
              </div>
            </div>
          </div>
        ))}
      </div>
    </div>
  );
};
