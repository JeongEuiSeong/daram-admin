import React, { useEffect, useState } from 'react';
import { ApiCallRecord, EnvironmentType, SdkClientMemberView, PolicyUsageResponse } from '../types';
import { fetchCallRecords, fetchPayload, fetchProjectSdkClients, fetchPolicyUsage } from '../api/client';
import { clientPolicyState } from '../utils/policyUsage';
import { Eye, ShieldAlert, X } from 'lucide-react';
import { Button } from '../components/Button';
import { navLabel } from '../navigation';

interface MonitoringProps {
  projectKey: string;
  envType: EnvironmentType;
}

export const MonitoringPage: React.FC<MonitoringProps> = ({ projectKey, envType }) => {
  const [records, setRecords] = useState<ApiCallRecord[]>([]);
  const [loading, setLoading] = useState(true);
  const [selectedPayload, setSelectedPayload] = useState<any>(null);
  const [payloadModal, setPayloadModal] = useState(false);

  const [sdkClients, setSdkClients] = useState<SdkClientMemberView[]>([]);

  // 권한 없음(403) 등 실패는 배너 없이 빈 상태로 조용히 처리한다.
  useEffect(() => {
    let cancelled = false;
    setSdkClients([]);
    fetchProjectSdkClients(projectKey)
      .then((list) => !cancelled && setSdkClients(list))
      .catch(() => !cancelled && setSdkClients([]));
    return () => {
      cancelled = true;
    };
  }, [projectKey]);

  const [usage, setUsage] = useState<PolicyUsageResponse | null>(null);

  useEffect(() => {
    let cancelled = false;
    setUsage(null);
    fetchPolicyUsage(projectKey, envType)
      .then((u) => !cancelled && setUsage(u))
      .catch(() => !cancelled && setUsage(null));
    return () => {
      cancelled = true;
    };
  }, [projectKey, envType]);

  const renderPolicyState = (c: SdkClientMemberView) => {
    if (c.envType !== envType) return <span className="text-slate-500">—</span>;
    const u = usage?.clients.find((x) => x.clientName === c.clientName);
    const state = clientPolicyState(u);
    if (state === 'UNKNOWN') return <span className="text-slate-500">알 수 없음</span>;
    if (state === 'OK') return <span className="text-emerald-700 font-semibold">정상</span>;
    return (
      <span className="text-amber-700 font-semibold">
        {u!.missingKeys.length > 0 && `누락 ${u!.missingKeys.length}`}
        {u!.missingKeys.length > 0 && u!.fallbackKeys.length > 0 && ' · '}
        {u!.fallbackKeys.length > 0 && `기본값 ${u!.fallbackKeys.length}`}
      </span>
    );
  };

  useEffect(() => {
    setLoading(true);
    fetchCallRecords(projectKey, envType)
      .then(setRecords)
      .catch(() => setRecords([]))
      .finally(() => setLoading(false));
  }, [projectKey, envType]);

  const handleViewPayload = async (recordId: number) => {
    const payload = await fetchPayload(recordId);
    setSelectedPayload(payload);
    setPayloadModal(true);
  };

  return (
    <div className="space-y-6">
      <div>
        <h2 className="text-xl font-bold text-slate-900">{navLabel('monitoring')}</h2>
        <p className="text-sm text-slate-500">
          API 호출 결과와 응답 시간을 확인하고, 개인정보를 가린 요청·응답 내용을 열어 볼 수 있습니다.
        </p>
      </div>

      <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
        <table className="w-full text-left text-xs">
          <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
            <tr>
              <th className="px-6 py-3.5">호출 시각</th>
              <th className="px-6 py-3.5">API ID</th>
              <th className="px-6 py-3.5">호출 방식</th>
              <th className="px-6 py-3.5">주소</th>
              <th className="px-6 py-3.5">상태 코드</th>
              <th className="px-6 py-3.5">응답시간</th>
              <th className="px-6 py-3.5">추적 ID</th>
              <th className="px-6 py-3.5 text-right">요청·응답 내용</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 text-slate-700">
            {records.length === 0 ? (
              <tr>
                <td colSpan={8} className="px-6 py-10 text-center text-slate-500">
                  수집된 API 호출 기록이 없습니다.
                </td>
              </tr>
            ) : (
              records.map((r) => (
                <tr key={r.id} className="hover:bg-slate-50">
                  <td className="px-6 py-3.5 text-slate-500">{new Date(r.createdAt).toLocaleTimeString()}</td>
                  <td className="px-6 py-3.5 font-mono font-bold text-slate-900">{r.apiId}</td>
                  <td className="px-6 py-3.5">
                    <span className="font-mono text-[11px] uppercase font-bold bg-slate-100 text-slate-700 px-1.5 py-0.5 rounded">
                      {r.httpMethod}
                    </span>
                  </td>
                  <td className="px-6 py-3.5 font-mono text-slate-600 truncate max-w-[200px]">{r.endpoint}</td>
                  <td className="px-6 py-3.5">
                    <span
                      className={`font-mono text-xs font-bold px-2 py-0.5 rounded-full ${
                        r.isSuccess ? 'bg-emerald-50 text-emerald-600' : 'bg-rose-50 text-rose-600'
                      }`}
                    >
                      {r.statusCode}
                    </span>
                  </td>
                  <td className="px-6 py-3.5 font-mono font-semibold text-slate-800">{r.responseTimeMs} ms</td>
                  <td className="px-6 py-3.5 font-mono text-slate-500 text-[11px] truncate max-w-[130px]">
                    {r.correlationId}
                  </td>
                  <td className="px-6 py-3.5 text-right">
                    <Button size="sm" onClick={() => handleViewPayload(r.id)} icon={<Eye size={13} />}>
                      내용 보기
                    </Button>
                  </td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>

      <div className="space-y-2">
        <h3 className="text-sm font-bold text-slate-900">연결된 서비스</h3>
        <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
          <table className="w-full text-left text-xs">
            <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
              <tr>
                <th className="px-6 py-3">이름</th>
                <th className="px-6 py-3">환경</th>
                <th className="px-6 py-3">상태</th>
                <th className="px-6 py-3">마지막 사용</th>
                <th className="px-6 py-3">정책 상태</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 text-slate-700">
              {sdkClients.length === 0 ? (
                <tr>
                  <td colSpan={5} className="px-6 py-6 text-center text-slate-500">
                    표시할 연결된 서비스가 없습니다.
                  </td>
                </tr>
              ) : (
                sdkClients.map((c) => (
                  <tr key={`${c.envType}-${c.clientName}`} className="hover:bg-slate-50">
                    <td className="px-6 py-3 font-mono font-bold text-slate-900">{c.clientName}</td>
                    <td className="px-6 py-3 font-mono">{c.envType}</td>
                    <td className="px-6 py-3">{c.status === 'ACTIVE' ? '사용 중' : c.status === 'REVOKED' ? '폐기됨' : c.status}</td>
                    <td className="px-6 py-3 font-mono text-[11px] text-slate-500">
                      {c.lastUsedAt ? new Date(c.lastUsedAt).toLocaleString('ko-KR') : '-'}
                    </td>
                    <td className="px-6 py-3">{renderPolicyState(c)}</td>
                  </tr>
                ))
              )}
            </tbody>
          </table>
        </div>
      </div>

      {/* Payload Modal */}
      {payloadModal && (
        <div className="fixed inset-0 bg-slate-900/40 backdrop-blur-sm flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-2xl max-w-2xl w-full p-6 shadow-2xl border border-slate-100 space-y-4">
            <div className="flex justify-between items-center pb-2 border-b border-slate-100">
              <h3 className="font-bold text-slate-900 text-base flex items-center gap-2">
                <ShieldAlert size={16} className="text-indigo-600" />
                요청·응답 내용 (개인정보는 가려서 표시, 조회 기록이 남습니다)
              </h3>
              <Button size="sm" onClick={() => setPayloadModal(false)} icon={<X size={14} />} title="닫기" aria-label="닫기" />
            </div>

            {selectedPayload ? (
              <div className="space-y-4 text-xs font-mono">
                <div>
                  <h4 className="font-bold text-slate-700 mb-1">요청 내용 (개인정보 가림):</h4>
                  <pre className="bg-slate-900 text-slate-200 p-3 rounded-lg overflow-auto max-h-40">
                    {selectedPayload.requestBody || '(비어있음)'}
                  </pre>
                </div>
                <div>
                  <h4 className="font-bold text-slate-700 mb-1">응답 내용 (개인정보 가림):</h4>
                  <pre className="bg-slate-900 text-slate-200 p-3 rounded-lg overflow-auto max-h-48">
                    {selectedPayload.responseBody || '(비어있음)'}
                  </pre>
                </div>
              </div>
            ) : (
              <p className="text-xs text-slate-500 py-6 text-center">
                요청·응답 내용이 저장되지 않았거나 보관 기간이 지났습니다. 기본 설정에서는 저장하지 않거나 오류 건만 저장합니다.
              </p>
            )}

            <div className="flex justify-end pt-2">
              <Button onClick={() => setPayloadModal(false)}>닫기</Button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
