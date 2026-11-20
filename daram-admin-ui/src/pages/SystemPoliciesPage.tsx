import React, { useEffect, useState } from 'react';
import { EnvironmentType, SystemPolicy } from '../types';
import { fetchDraft } from '../api/client';
import { FileCode2, Check } from 'lucide-react';

interface SystemPoliciesProps {
  projectKey: string;
  envType: EnvironmentType;
}

export const SystemPoliciesPage: React.FC<SystemPoliciesProps> = ({ projectKey, envType }) => {
  const [policies, setPolicies] = useState<SystemPolicy[]>([]);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    setLoading(true);
    fetchDraft(projectKey, envType)
      .then((draft) => {
        if (draft && typeof draft.contentJson === 'string') {
          try {
            const parsed = JSON.parse(draft.contentJson);
            setPolicies(Array.isArray(parsed.systemPolicies) ? parsed.systemPolicies : []);
          } catch (err) {
            setPolicies([]);
          }
        } else {
          setPolicies([]);
        }
      })
      .catch(() => setPolicies([]))
      .finally(() => setLoading(false));
  }, [projectKey, envType]);

  return (
    <div className="space-y-6">
      <div>
        <h2 className="text-xl font-bold text-slate-900">System Policies 관리</h2>
        <p className="text-sm text-slate-500">
          비즈니스 코드 재배포 없이 변경 가능한 타입 안전 운영 정책(String, Number, Boolean, JSON)을 관리합니다.
        </p>
      </div>

      <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
        <table className="w-full text-left text-xs">
          <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
            <tr>
              <th className="px-6 py-3.5">정책 키 (Policy Key)</th>
              <th className="px-6 py-3.5">이름</th>
              <th className="px-6 py-3.5">데이터 타입</th>
              <th className="px-6 py-3.5">기본값 (Default)</th>
              <th className="px-6 py-3.5">현재 적용값 (Current)</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 text-slate-700">
            {policies.map((p) => (
              <tr key={p.policyKey} className="hover:bg-slate-50">
                <td className="px-6 py-4 font-mono font-bold text-slate-800">{p.policyKey}</td>
                <td className="px-6 py-4 font-medium text-slate-900">{p.name}</td>
                <td className="px-6 py-4">
                  <span className="font-mono text-[11px] font-semibold bg-slate-100 text-slate-700 px-2 py-0.5 rounded">
                    {p.dataType}
                  </span>
                </td>
                <td className="px-6 py-4 font-mono text-slate-400">{p.defaultValue}</td>
                <td className="px-6 py-4 font-mono font-bold text-indigo-600">
                  {p.currentValue || p.defaultValue}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  );
};
