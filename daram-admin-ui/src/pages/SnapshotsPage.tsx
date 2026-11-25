import React, { useEffect, useState } from 'react';
import { EnvironmentType, SnapshotEntity } from '../types';
import { fetchSnapshots, rollbackSnapshot } from '../api/client';
import { RotateCcw, CheckCircle2, History, AlertCircle, ShieldAlert } from 'lucide-react';

interface SnapshotsProps {
  projectKey: string;
  envType: EnvironmentType;
  operator: string;
  canWrite?: boolean;
}

export const SnapshotsPage: React.FC<SnapshotsProps> = ({ projectKey, envType, operator, canWrite = true }) => {
  const [snapshots, setSnapshots] = useState<SnapshotEntity[]>([]);
  const [loading, setLoading] = useState(true);
  const [msg, setMsg] = useState<{ type: 'success' | 'error'; text: string } | null>(null);

  const loadSnapshots = () => {
    setLoading(true);
    fetchSnapshots(projectKey, envType)
      .then(setSnapshots)
      .catch(() => setSnapshots([]))
      .finally(() => setLoading(false));
  };

  useEffect(() => {
    loadSnapshots();
  }, [projectKey, envType]);

  const handleRollback = async (targetVersion: number) => {
    if (!window.confirm(`정말로 v${targetVersion} 스냅샷으로 롤백하시겠습니까? (새 최신 버전으로 안전하게 재발행됩니다)`)) {
      return;
    }
    setMsg(null);
    try {
      const snap = await rollbackSnapshot(projectKey, envType, targetVersion, operator);
      setMsg({
        type: 'success',
        text: `과거 v${targetVersion} 설정이 신규 스냅샷 v${snap.version}으로 롤백 배포되었습니다!`,
      });
      loadSnapshots();
    } catch (e: any) {
      setMsg({ type: 'error', text: e.message });
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h2 className="text-xl font-bold text-slate-900">배포 스냅샷 버전 이력 & 롤백 (Rollback)</h2>
          <p className="text-sm text-slate-500">
            모든 배포된 스냅샷은 불변(Immutable)으로 보관되며, 필요 시 과거 특정 버전으로 1-Click 원자적 롤백할 수 있습니다.
          </p>
        </div>
        {!canWrite && (
          <span className="px-3 py-1.5 rounded-lg bg-amber-50 border border-amber-200 text-amber-800 text-xs font-semibold flex items-center gap-1.5 shadow-sm">
            <ShieldAlert size={14} className="text-amber-600" />
            읽기 전용 모드 (롤백 권한 없음)
          </span>
        )}
      </div>

      {msg && (
        <div
          className={`p-4 rounded-xl flex items-center gap-3 text-sm ${
            msg.type === 'success' ? 'bg-emerald-50 text-emerald-800 border border-emerald-200' : 'bg-rose-50 text-rose-800 border border-rose-200'
          }`}
        >
          {msg.type === 'success' ? <CheckCircle2 size={18} /> : <AlertCircle size={18} />}
          <span>{msg.text}</span>
        </div>
      )}

      <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
        <table className="w-full text-left text-xs">
          <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
            <tr>
              <th className="px-6 py-3.5">버전</th>
              <th className="px-6 py-3.5">스냅샷 식별자</th>
              <th className="px-6 py-3.5">배포 작업자</th>
              <th className="px-6 py-3.5">배포 일시</th>
              <th className="px-6 py-3.5">무결성 해시 (SHA-256)</th>
              <th className="px-6 py-3.5 text-right">작업</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 text-slate-700">
            {snapshots.map((snap, idx) => {
              const isCurrent = idx === 0;
              return (
                <tr key={snap.snapshotId} className={isCurrent ? 'bg-indigo-50/40' : 'hover:bg-slate-50'}>
                  <td className="px-6 py-4 font-bold text-slate-900">
                    <span className="flex items-center gap-2">
                      v{snap.version}
                      {isCurrent && (
                        <span className="bg-indigo-600 text-white font-mono text-[10px] px-2 py-0.5 rounded-full font-semibold">
                          CURRENT ACTIVE
                        </span>
                      )}
                    </span>
                  </td>
                  <td className="px-6 py-4 font-mono font-medium text-slate-600">{snap.snapshotId}</td>
                  <td className="px-6 py-4 font-medium text-slate-800">{snap.publishedBy}</td>
                  <td className="px-6 py-4 text-slate-500">{new Date(snap.publishedAt).toLocaleString()}</td>
                  <td className="px-6 py-4 font-mono text-slate-400 truncate max-w-[180px]">{snap.snapshotHash}</td>
                  <td className="px-6 py-4 text-right">
                    {!isCurrent && canWrite && (
                      <button
                        onClick={() => handleRollback(snap.version)}
                        className="px-3 py-1.5 rounded-md border border-slate-300 hover:bg-slate-100 text-slate-700 text-xs font-semibold inline-flex items-center gap-1.5 transition-colors"
                      >
                        <RotateCcw size={13} />
                        이 버전으로 롤백
                      </button>
                    )}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </div>
  );
};
