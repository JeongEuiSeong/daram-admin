import React, { useEffect, useState } from 'react';
import { EnvironmentType, MonitoringSummary, SnapshotEntity } from '../types';
import { fetchMonitoringSummary, fetchSnapshots } from '../api/client';
import { Activity, CheckCircle, AlertTriangle, Clock, Layers, ShieldCheck } from 'lucide-react';

interface DashboardProps {
  projectKey: string;
  envType: EnvironmentType;
}

export const DashboardPage: React.FC<DashboardProps> = ({ projectKey, envType }) => {
  const [summary, setSummary] = useState<MonitoringSummary | null>(null);
  const [snapshots, setSnapshots] = useState<SnapshotEntity[]>([]);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    setLoading(true);
    Promise.all([
      fetchMonitoringSummary(projectKey, envType).catch(() => null),
      fetchSnapshots(projectKey, envType).catch(() => []),
    ]).then(([sumData, snapData]) => {
      setSummary(sumData);
      setSnapshots(snapData);
      setLoading(false);
    });
  }, [projectKey, envType]);

  const latestSnapshot = Array.isArray(snapshots) && snapshots.length > 0 ? snapshots[0] : null;

  return (
    <div className="space-y-6">
      <div>
        <h2 className="text-xl font-bold text-slate-900">운영 대시보드 (Operational Dashboard)</h2>
        <p className="text-sm text-slate-500">
          현재 프로젝트 <span className="font-semibold text-slate-800">{projectKey}</span> ({envType} 환경)의 핵심
          상태 및 호출 지표입니다.
        </p>
      </div>

      {/* KPI Cards */}
      <div className="grid grid-cols-1 md:grid-cols-4 gap-5">
        <div className="bg-white p-5 rounded-xl border border-slate-200 shadow-sm flex items-center justify-between">
          <div>
            <p className="text-xs font-semibold text-slate-400 uppercase tracking-wider">총 API 호출 수</p>
            <h3 className="text-2xl font-extrabold text-slate-800 mt-1">
              {summary ? summary.totalCalls.toLocaleString() : '0'}
            </h3>
          </div>
          <div className="w-11 h-11 rounded-lg bg-indigo-50 text-indigo-600 flex items-center justify-center">
            <Activity size={22} />
          </div>
        </div>

        <div className="bg-white p-5 rounded-xl border border-slate-200 shadow-sm flex items-center justify-between">
          <div>
            <p className="text-xs font-semibold text-slate-400 uppercase tracking-wider">호출 성공률</p>
            <h3 className="text-2xl font-extrabold text-emerald-600 mt-1">
              {summary ? `${summary.successRate.toFixed(1)}%` : '100%'}
            </h3>
          </div>
          <div className="w-11 h-11 rounded-lg bg-emerald-50 text-emerald-600 flex items-center justify-center">
            <CheckCircle size={22} />
          </div>
        </div>

        <div className="bg-white p-5 rounded-xl border border-slate-200 shadow-sm flex items-center justify-between">
          <div>
            <p className="text-xs font-semibold text-slate-400 uppercase tracking-wider">실패 / 오류 건수</p>
            <h3 className="text-2xl font-extrabold text-rose-600 mt-1">
              {summary ? summary.failureCalls.toLocaleString() : '0'}
            </h3>
          </div>
          <div className="w-11 h-11 rounded-lg bg-rose-50 text-rose-600 flex items-center justify-center">
            <AlertTriangle size={22} />
          </div>
        </div>

        <div className="bg-white p-5 rounded-xl border border-slate-200 shadow-sm flex items-center justify-between">
          <div>
            <p className="text-xs font-semibold text-slate-400 uppercase tracking-wider">적용 스냅샷 버전</p>
            <h3 className="text-2xl font-extrabold text-slate-800 mt-1">
              {latestSnapshot ? `v${latestSnapshot.version}` : 'v0 (Empty)'}
            </h3>
          </div>
          <div className="w-11 h-11 rounded-lg bg-purple-50 text-purple-600 flex items-center justify-center">
            <Layers size={22} />
          </div>
        </div>
      </div>

      {/* Details Box */}
      <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
        <div className="bg-white p-6 rounded-xl border border-slate-200 shadow-sm">
          <div className="flex items-center justify-between mb-4 pb-2 border-b border-slate-100">
            <h4 className="font-bold text-slate-800 flex items-center gap-2">
              <ShieldCheck size={18} className="text-indigo-600" />
              배포 및 거버넌스 상태
            </h4>
            <span className="text-xs font-mono bg-slate-100 px-2 py-0.5 rounded text-slate-600">
              {envType === 'PROD' ? '승인 필수 (Strict RBAC)' : '즉시 배포 (Fast Track)'}
            </span>
          </div>

          {latestSnapshot ? (
            <div className="space-y-3 text-sm">
              <div className="flex justify-between">
                <span className="text-slate-500">스냅샷 식별자:</span>
                <span className="font-mono text-slate-800 font-medium">{latestSnapshot.snapshotId}</span>
              </div>
              <div className="flex justify-between">
                <span className="text-slate-500">배포 일시:</span>
                <span className="text-slate-800">{new Date(latestSnapshot.publishedAt).toLocaleString()}</span>
              </div>
              <div className="flex justify-between">
                <span className="text-slate-500">배포 작업자:</span>
                <span className="text-slate-800 font-semibold">{latestSnapshot.publishedBy}</span>
              </div>
              <div className="flex justify-between">
                <span className="text-slate-500">무결성 해시(SHA-256):</span>
                <span className="font-mono text-xs text-slate-600 truncate max-w-[220px]">
                  {latestSnapshot.snapshotHash}
                </span>
              </div>
            </div>
          ) : (
            <p className="text-sm text-slate-400 py-4 text-center">아직 배포된 스냅샷이 없습니다.</p>
          )}
        </div>

        <div className="bg-white p-6 rounded-xl border border-slate-200 shadow-sm">
          <div className="flex items-center justify-between mb-4 pb-2 border-b border-slate-100">
            <h4 className="font-bold text-slate-800 flex items-center gap-2">
              <Clock size={18} className="text-indigo-600" />
              SDK 런타임 안정성 가이드
            </h4>
            <span className="text-xs text-emerald-600 bg-emerald-50 px-2 py-0.5 rounded font-bold">
              Fail-safe Active
            </span>
          </div>
          <ul className="text-xs text-slate-600 space-y-2 list-disc list-inside">
            <li>각 애플리케이션에 탑재된 Embedded SDK가 외부 API를 직접 호출합니다.</li>
            <li>관리 서버가 다운되더라도 로컬 디스크/메모리 캐시를 통해 장애 없이 호출이 유지됩니다.</li>
            <li>PROD 환경의 설정 변경은 작성자 본인 승인이 원천 차단되며 제3자 검토를 거칩니다.</li>
            <li>장애 발생 시 [스냅샷 버전 & 롤백] 탭에서 1-Click 원자적 롤백이 가능합니다.</li>
          </ul>
        </div>
      </div>
    </div>
  );
};
