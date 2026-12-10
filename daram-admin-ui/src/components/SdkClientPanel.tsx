import React, { useCallback, useEffect, useState } from 'react';
import { AlertTriangle, Plus, RefreshCw, ShieldOff, X } from 'lucide-react';
import { EnvironmentType, SdkClient, SdkClientList } from '../types';
import { ApiError, createSdkClient, fetchSdkClients, revokeSdkClient, rotateSdkClientKey } from '../api/client';
import { IssuedKeyModal } from './IssuedKeyModal';

interface Props {
  projectKey: string;
  archived: boolean;
  onClose: () => void;
  onSessionLost: () => void;
}

export const CLIENT_NAME_PATTERN = /^[a-z0-9-]{3,48}$/;
export const isValidClientName = (name: string) => CLIENT_NAME_PATTERN.test(name);
/** 교체 유예 시간 검증 (1~168 정수) */
export const isValidGraceHours = (v: number) => Number.isInteger(v) && v >= 1 && v <= 168;

const ENVS: EnvironmentType[] = ['DEV', 'QA', 'PROD'];
const fmt = (iso?: string | null) => (iso ? new Date(iso).toLocaleString('ko-KR') : '-');

type Confirm = { kind: 'rotate'; client: SdkClient } | { kind: 'revoke'; client: SdkClient } | null;

export const SdkClientPanel: React.FC<Props> = ({ projectKey, archived, onClose, onSessionLost }) => {
  const [data, setData] = useState<SdkClientList>({ clients: [], keyless: [] });
  const [loading, setLoading] = useState(true);
  const [msg, setMsg] = useState<{ type: 'success' | 'error'; text: string } | null>(null);

  const [envType, setEnvType] = useState<EnvironmentType>('DEV');
  const [clientName, setClientName] = useState('');
  const [busy, setBusy] = useState(false);

  const [confirm, setConfirm] = useState<Confirm>(null);
  const [graceHours, setGraceHours] = useState('24');
  const [revokeInput, setRevokeInput] = useState('');

  // 원문 키는 이 state에만 존재하며 모달을 닫을 때 지운다.
  const [issued, setIssued] = useState<{ clientName: string; rawKey: string } | null>(null);

  const handleError = useCallback(
    (e: any) => {
      if (e instanceof ApiError && e.status === 401) {
        onSessionLost();
        return;
      }
      setMsg({ type: 'error', text: e.message });
    },
    [onSessionLost]
  );

  const load = useCallback(async () => {
    setLoading(true);
    try {
      setData(await fetchSdkClients(projectKey));
    } catch (e: any) {
      handleError(e);
    } finally {
      setLoading(false);
    }
  }, [projectKey, handleError]);

  useEffect(() => {
    load();
  }, [load]);

  const nameError = clientName && !isValidClientName(clientName) ? '소문자/숫자/하이픈, 3~48자여야 합니다.' : null;

  const handleCreate = async (e: React.FormEvent) => {
    e.preventDefault();
    if (busy || archived || !isValidClientName(clientName)) return;
    setBusy(true);
    setMsg(null);
    try {
      const res = await createSdkClient(projectKey, { envType, clientName });
      setIssued({ clientName: res.clientName, rawKey: res.rawKey });
      setClientName('');
      await load();
    } catch (e: any) {
      handleError(e);
    } finally {
      setBusy(false);
    }
  };

  const closeConfirm = () => {
    setConfirm(null);
    setRevokeInput('');
    setGraceHours('24');
  };

  const graceNum = Number(graceHours);
  const graceValid = graceHours.trim() !== '' && isValidGraceHours(graceNum);

  const handleRotate = async () => {
    if (confirm?.kind !== 'rotate' || busy || archived || !graceValid) return;
    setBusy(true);
    setMsg(null);
    try {
      const res = await rotateSdkClientKey(projectKey, confirm.client.id, graceNum);
      closeConfirm();
      setIssued({ clientName: res.clientName, rawKey: res.rawKey });
      await load();
    } catch (e: any) {
      handleError(e);
    } finally {
      setBusy(false);
    }
  };

  const handleRevoke = async () => {
    if (confirm?.kind !== 'revoke' || busy || revokeInput !== confirm.client.clientName) return;
    setBusy(true);
    setMsg(null);
    try {
      await revokeSdkClient(projectKey, confirm.client.id);
      setMsg({ type: 'success', text: `SDK 클라이언트 '${confirm.client.clientName}'가 폐기되었습니다.` });
      closeConfirm();
      await load();
    } catch (e: any) {
      handleError(e);
    } finally {
      setBusy(false);
    }
  };

  const statusBadge = (status: string) => (
    <span
      className={`text-[11px] font-bold px-2 py-0.5 rounded-full border ${
        status === 'ACTIVE'
          ? 'bg-emerald-50 text-emerald-700 border-emerald-200'
          : status === 'REVOKED'
            ? 'bg-rose-50 text-rose-700 border-rose-200'
            : 'bg-amber-50 text-amber-700 border-amber-200'
      }`}
    >
      {status}
    </span>
  );

  return (
    <div className="fixed inset-0 bg-slate-900/60 backdrop-blur-sm z-50 flex items-center justify-center p-4">
      <div className="bg-white rounded-2xl max-w-4xl w-full max-h-[90vh] overflow-auto p-6 shadow-2xl border border-slate-200 space-y-5">
        <div className="flex items-center justify-between">
          <h3 className="text-base font-bold text-slate-900">
            SDK 클라이언트 - <span className="font-mono">{projectKey}</span>
          </h3>
          <button onClick={onClose} className="text-slate-400 hover:text-slate-600" title="닫기">
            <X size={16} />
          </button>
        </div>

        {archived && (
          <div className="p-3 rounded-xl border border-amber-200 bg-amber-50 text-amber-800 text-xs font-semibold">
            보관된 프로젝트입니다. 클라이언트 등록과 키 교체는 할 수 없고, 폐기만 가능합니다.
          </div>
        )}

        {msg && (
          <div
            className={`p-3 rounded-xl flex items-center justify-between text-xs font-medium border ${
              msg.type === 'success' ? 'bg-emerald-50 text-emerald-800 border-emerald-200' : 'bg-rose-50 text-rose-800 border-rose-200'
            }`}
          >
            <div className="flex items-center gap-2">
              <AlertTriangle size={14} />
              <span>{msg.text}</span>
            </div>
            <button onClick={() => setMsg(null)} className="text-slate-400 hover:text-slate-600">
              <X size={14} />
            </button>
          </div>
        )}

        <form onSubmit={handleCreate} className="flex flex-wrap items-start gap-2">
          <select
            value={envType}
            onChange={(e) => setEnvType(e.target.value as EnvironmentType)}
            disabled={archived}
            className="px-3 py-2 border border-slate-200 rounded-xl text-xs bg-slate-50 focus:outline-none focus:ring-2 focus:ring-indigo-500 disabled:opacity-50"
          >
            {ENVS.map((e) => (
              <option key={e} value={e}>
                {e}
              </option>
            ))}
          </select>
          <div className="flex-1 min-w-[200px]">
            <input
              type="text"
              value={clientName}
              onChange={(e) => setClientName(e.target.value)}
              disabled={archived}
              placeholder="클라이언트 이름 (예: billing-api)"
              className="w-full px-3 py-2 border border-slate-200 rounded-xl text-xs font-mono focus:outline-none focus:ring-2 focus:ring-indigo-500 disabled:bg-slate-100"
            />
            {nameError && <p className="text-[10px] text-rose-600 mt-1">{nameError}</p>}
          </div>
          <button
            type="submit"
            disabled={archived || busy || !isValidClientName(clientName)}
            className="px-4 py-2 bg-indigo-600 hover:bg-indigo-700 disabled:bg-slate-300 disabled:cursor-not-allowed text-white rounded-xl text-xs font-bold flex items-center gap-1.5"
          >
            <Plus size={14} />
            등록
          </button>
        </form>

        <div className="rounded-xl border border-slate-200 overflow-hidden">
          <table className="w-full text-left text-xs">
            <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
              <tr>
                <th className="px-4 py-3">Env</th>
                <th className="px-4 py-3">이름</th>
                <th className="px-4 py-3">상태</th>
                <th className="px-4 py-3">키 (prefix / 상태)</th>
                <th className="px-4 py-3">마지막 사용</th>
                <th className="px-4 py-3 text-right">작업</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 text-slate-700">
              {loading && (
                <tr>
                  <td colSpan={6} className="px-4 py-5 text-center text-slate-400">
                    불러오는 중...
                  </td>
                </tr>
              )}
              {!loading && data.clients.length === 0 && (
                <tr>
                  <td colSpan={6} className="px-4 py-5 text-center text-slate-400">
                    등록된 SDK 클라이언트가 없습니다.
                  </td>
                </tr>
              )}
              {data.clients.map((c) => {
                const revoked = c.status === 'REVOKED';
                return (
                  <tr key={c.id} className="hover:bg-slate-50">
                    <td className="px-4 py-3 font-mono font-bold">{c.envType}</td>
                    <td className="px-4 py-3 font-mono font-bold text-slate-900">{c.clientName}</td>
                    <td className="px-4 py-3">{statusBadge(c.status)}</td>
                    <td className="px-4 py-3 space-y-0.5">
                      {c.keys.length === 0 && <span className="text-slate-400">-</span>}
                      {c.keys.map((k) => (
                        <div key={k.keyPrefix} className="font-mono text-[11px]">
                          {k.keyPrefix}… <span className="text-slate-500 font-sans">({k.status}</span>
                          {k.expiresAt && <span className="text-slate-400 font-sans">, 만료 {fmt(k.expiresAt)}</span>}
                          <span className="text-slate-500 font-sans">)</span>
                        </div>
                      ))}
                    </td>
                    <td className="px-4 py-3 font-mono text-[11px] text-slate-500">{fmt(c.lastUsedAt)}</td>
                    <td className="px-4 py-3">
                      <div className="flex items-center justify-end gap-1.5">
                        <button
                          onClick={() => setConfirm({ kind: 'rotate', client: c })}
                          disabled={archived || revoked}
                          className="px-2.5 py-1 bg-amber-600 hover:bg-amber-700 disabled:bg-slate-300 disabled:cursor-not-allowed text-white rounded-lg font-bold text-xs flex items-center gap-1"
                        >
                          <RefreshCw size={12} />
                          교체
                        </button>
                        <button
                          onClick={() => setConfirm({ kind: 'revoke', client: c })}
                          disabled={revoked}
                          className="px-2.5 py-1 bg-rose-600 hover:bg-rose-700 disabled:bg-slate-300 disabled:cursor-not-allowed text-white rounded-lg font-bold text-xs flex items-center gap-1"
                        >
                          <ShieldOff size={12} />
                          폐기
                        </button>
                      </div>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>

        <div>
          <h4 className="text-xs font-bold text-slate-700 mb-2">최근 24시간 키 없는 요청</h4>
          <div className="rounded-xl border border-slate-200 overflow-hidden">
            <table className="w-full text-left text-xs">
              <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
                <tr>
                  <th className="px-4 py-2.5">Env</th>
                  <th className="px-4 py-2.5">인스턴스</th>
                  <th className="px-4 py-2.5">경로 그룹</th>
                  <th className="px-4 py-2.5">마지막 요청</th>
                  <th className="px-4 py-2.5 text-right">횟수</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100 text-slate-700">
                {data.keyless.length === 0 && (
                  <tr>
                    <td colSpan={5} className="px-4 py-4 text-center text-slate-400">
                      최근 24시간 동안 키 없는 요청이 없습니다.
                    </td>
                  </tr>
                )}
                {data.keyless.map((k, i) => (
                  <tr key={`${k.envType}-${k.instanceId}-${k.pathGroup}-${i}`}>
                    <td className="px-4 py-2.5 font-mono">{k.envType}</td>
                    <td className="px-4 py-2.5 font-mono">{k.instanceId ?? '-'}</td>
                    <td className="px-4 py-2.5 font-mono">{k.pathGroup ?? '-'}</td>
                    <td className="px-4 py-2.5 font-mono text-[11px] text-slate-500">{fmt(k.lastSeenAt)}</td>
                    <td className="px-4 py-2.5 font-mono text-right">{k.hitCount}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      </div>

      {confirm?.kind === 'rotate' && (
        <div className="fixed inset-0 bg-slate-900/60 z-[55] flex items-center justify-center p-4">
          <div className="bg-white rounded-2xl max-w-sm w-full p-6 shadow-2xl border border-slate-200 space-y-4">
            <h3 className="text-base font-bold text-slate-900">키 교체 - {confirm.client.clientName}</h3>
            <p className="text-xs text-slate-600">새 키를 발급합니다. 기존 키는 유예 시간 동안만 계속 사용할 수 있습니다.</p>
            <div>
              <label className="block text-xs font-bold text-slate-700 mb-1">유예 시간 (시간, 1~168)</label>
              <input
                type="number"
                min={1}
                max={168}
                step={1}
                value={graceHours}
                onChange={(e) => setGraceHours(e.target.value)}
                className="w-full px-3 py-2 border border-slate-200 rounded-xl text-xs font-mono focus:outline-none focus:ring-2 focus:ring-indigo-500"
              />
              {!graceValid && <p className="text-[10px] text-rose-600 mt-1">1~168 사이의 정수를 입력하세요.</p>}
            </div>
            <div className="flex gap-2 pt-3 border-t border-slate-100">
              <button onClick={closeConfirm} className="w-1/3 py-2.5 bg-slate-100 hover:bg-slate-200 text-slate-700 rounded-xl text-xs font-bold">
                취소
              </button>
              <button
                onClick={handleRotate}
                disabled={busy || !graceValid}
                className="w-2/3 py-2.5 bg-amber-600 hover:bg-amber-700 disabled:bg-slate-300 text-white rounded-xl text-xs font-bold"
              >
                교체
              </button>
            </div>
          </div>
        </div>
      )}

      {confirm?.kind === 'revoke' && (
        <div className="fixed inset-0 bg-slate-900/60 z-[55] flex items-center justify-center p-4">
          <div className="bg-white rounded-2xl max-w-sm w-full p-6 shadow-2xl border border-slate-200 space-y-4">
            <h3 className="text-base font-bold text-slate-900">클라이언트 폐기 - {confirm.client.clientName}</h3>
            <p className="text-xs text-rose-700 font-semibold">즉시 모든 키가 무효화됩니다.</p>
            <div>
              <label className="block text-xs font-bold text-slate-700 mb-1">
                확인을 위해 클라이언트 이름 <span className="font-mono">{confirm.client.clientName}</span>을(를) 입력하세요
              </label>
              <input
                type="text"
                value={revokeInput}
                onChange={(e) => setRevokeInput(e.target.value)}
                className="w-full px-3 py-2 border border-slate-200 rounded-xl text-xs font-mono focus:outline-none focus:ring-2 focus:ring-rose-500"
              />
            </div>
            <div className="flex gap-2 pt-3 border-t border-slate-100">
              <button onClick={closeConfirm} className="w-1/3 py-2.5 bg-slate-100 hover:bg-slate-200 text-slate-700 rounded-xl text-xs font-bold">
                취소
              </button>
              <button
                onClick={handleRevoke}
                disabled={busy || revokeInput !== confirm.client.clientName}
                className="w-2/3 py-2.5 bg-rose-600 hover:bg-rose-700 disabled:bg-slate-300 text-white rounded-xl text-xs font-bold"
              >
                폐기
              </button>
            </div>
          </div>
        </div>
      )}

      {issued && <IssuedKeyModal clientName={issued.clientName} rawKey={issued.rawKey} onClose={() => setIssued(null)} />}
    </div>
  );
};
