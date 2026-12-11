import React, { useEffect, useState } from 'react';
import { ProjectSummary, DeletionPreview } from '../types';
import { ApiError, deleteProjectPermanently, fetchDeletionPreview } from '../api/client';
import { AlertTriangle, CheckCircle2, Trash2, X, XCircle } from 'lucide-react';
import { Button } from './Button';

interface Props {
  project: ProjectSummary;
  onClose: () => void;
  /** 삭제 완료 후 목록 갱신 */
  onDeleted: () => void;
  /** 423(OTP 한도 초과, 세션 무효화) / 401(세션 만료) 발생 시 로그인 화면으로 이동 */
  onSessionLost: () => void;
}

type Step = 1 | 2 | 3 | 4;

const STEP_LABELS = ['삭제 전 점검', '프로젝트 키 확인', 'OTP 인증', '삭제 결과'];

export const ProjectDeleteWizard: React.FC<Props> = ({ project, onClose, onDeleted, onSessionLost }) => {
  const [step, setStep] = useState<Step>(1);
  const [preview, setPreview] = useState<DeletionPreview | null>(null);
  const [previewError, setPreviewError] = useState<string | null>(null);
  const [confirmKey, setConfirmKey] = useState('');
  const [otp, setOtp] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [sessionLost, setSessionLost] = useState(false);
  const [deleted, setDeleted] = useState<Record<string, number> | null>(null);

  useEffect(() => {
    fetchDeletionPreview(project.projectKey)
      .then(setPreview)
      .catch((e: any) => {
        if (e instanceof ApiError && e.status === 401) {
          onSessionLost();
          return;
        }
        setPreviewError(e.message);
      });
  }, [project.projectKey]);

  const keyMatches = confirmKey === project.projectKey;
  const otpValid = /^\d{6}$/.test(otp);

  const handleDelete = async () => {
    if (!keyMatches || !otpValid || submitting) return;
    setSubmitting(true);
    setError(null);
    try {
      const res = await deleteProjectPermanently(project.projectKey, confirmKey, otp);
      setDeleted(res.deleted ?? {});
      setStep(4);
      onDeleted();
    } catch (e: any) {
      if (e instanceof ApiError && (e.status === 423 || e.status === 401)) {
        // 423: OTP 5회 실패로 세션이 무효화됨 / 401: 세션 만료. 더 이상 진행 불가.
        setSessionLost(true);
        setError(
          e.status === 423
            ? e.message || 'OTP를 5번 연속 틀려 로그아웃되었습니다. 다시 로그인해 주세요.'
            : e.message || '로그인 시간이 만료되었습니다. 다시 로그인해 주세요.'
        );
      } else {
        // 409: 사전조건 미충족 또는 OTP 불일치
        setError(e.message);
        setOtp('');
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="fixed inset-0 bg-slate-900/60 backdrop-blur-sm z-50 flex items-center justify-center p-4">
      <div className="bg-white rounded-2xl max-w-lg w-full p-6 shadow-2xl border border-slate-200">
        <div className="flex items-start justify-between mb-4">
          <h3 className="text-base font-bold text-rose-700 flex items-center gap-2">
            <Trash2 size={18} />
            프로젝트 완전 삭제 — <span className="font-mono">{project.projectKey}</span>
          </h3>
          {!sessionLost && (
            <Button size="sm" onClick={onClose} icon={<X size={16} />} title="닫기" aria-label="닫기" />
          )}
        </div>

        <ol className="flex items-center gap-2 mb-5 text-[11px] font-semibold">
          {STEP_LABELS.map((label, i) => {
            const n = (i + 1) as Step;
            const active = n === step;
            const done = n < step;
            return (
              <li
                key={label}
                className={`flex-1 text-center py-1 rounded-md border ${
                  active
                    ? 'bg-rose-600 text-white border-rose-600'
                    : done
                    ? 'bg-rose-50 text-rose-700 border-rose-200'
                    : 'bg-slate-50 text-slate-500 border-slate-200'
                }`}
              >
                {n}. {label}
              </li>
            );
          })}
        </ol>

        {step === 1 && (
          <div className="space-y-4">
            {previewError && (
              <div className="p-3 rounded-lg bg-rose-50 border border-rose-200 text-xs text-rose-800">{previewError}</div>
            )}
            {!preview && !previewError && <p className="text-xs text-slate-500">삭제할 수 있는지 점검하는 중...</p>}
            {preview && (
              <>
                <ul className="space-y-2">
                  {preview.preconditions.map((c) => (
                    <li
                      key={c.code}
                      className={`flex items-start gap-2 p-2.5 rounded-lg border text-xs ${
                        c.passed
                          ? 'bg-emerald-50 border-emerald-200 text-emerald-800'
                          : 'bg-rose-50 border-rose-200 text-rose-800'
                      }`}
                    >
                      {c.passed ? <CheckCircle2 size={14} className="mt-0.5" /> : <XCircle size={14} className="mt-0.5" />}
                      <span>{c.message}</span>
                    </li>
                  ))}
                </ul>
                <div>
                  <p className="text-xs font-bold text-slate-700 mb-1">삭제될 데이터 건수</p>
                  <div className="border border-slate-200 rounded-lg divide-y divide-slate-100 text-xs max-h-48 overflow-y-auto">
                    {Object.entries(preview.rowCounts).map(([table, count]) => (
                      <div key={table} className="flex justify-between px-3 py-1.5">
                        <span className="font-mono text-slate-600">{table}</span>
                        <span className="font-mono font-bold text-slate-900">{count.toLocaleString()}건</span>
                      </div>
                    ))}
                    {Object.keys(preview.rowCounts).length === 0 && (
                      <div className="px-3 py-2 text-slate-500">삭제 대상 데이터가 없습니다.</div>
                    )}
                  </div>
                </div>
                {!preview.deletable && (
                  <p className="text-xs text-rose-700 font-semibold">
                    모든 점검 항목을 통과해야 삭제를 진행할 수 있습니다.
                  </p>
                )}
              </>
            )}
            <div className="flex gap-2 pt-3 border-t border-slate-100">
              <Button className="w-1/3 justify-center" onClick={onClose}>
                취소
              </Button>
              <Button className="w-2/3 justify-center" onClick={() => setStep(2)} disabled={!preview?.deletable}>
                다음
              </Button>
            </div>
          </div>
        )}

        {step === 2 && (
          <div className="space-y-4">
            <div className="p-3 rounded-lg bg-amber-50 border border-amber-200 text-xs text-amber-800 flex gap-2">
              <AlertTriangle size={14} className="mt-0.5 shrink-0" />
              <span>삭제하면 되돌릴 수 없습니다. 계속하려면 프로젝트 키를 정확히 입력하세요.</span>
            </div>
            <div>
              <label className="block text-xs font-bold text-slate-700 mb-1">
                프로젝트 키 입력: <span className="font-mono text-rose-700">{project.projectKey}</span>
              </label>
              <input
                type="text"
                value={confirmKey}
                onChange={(e) => setConfirmKey(e.target.value)}
                autoFocus
                className="w-full px-3 py-2 border border-slate-200 rounded-xl text-xs font-mono focus:outline-none focus:ring-2 focus:ring-rose-400"
              />
            </div>
            <div className="flex gap-2 pt-3 border-t border-slate-100">
              <Button className="w-1/3 justify-center" onClick={() => setStep(1)}>
                이전
              </Button>
              <Button className="w-2/3 justify-center" onClick={() => setStep(3)} disabled={!keyMatches}>
                다음
              </Button>
            </div>
          </div>
        )}

        {step === 3 && (
          <div className="space-y-4">
            <div>
              <label className="block text-xs font-bold text-slate-700 mb-1">OTP 인증번호 (6자리)</label>
              <input
                type="text"
                inputMode="numeric"
                maxLength={6}
                value={otp}
                onChange={(e) => setOtp(e.target.value.replace(/\D/g, ''))}
                autoFocus
                disabled={sessionLost}
                placeholder="000000"
                className="w-full px-3 py-2 border border-slate-200 rounded-xl text-sm font-mono tracking-[0.4em] text-center focus:outline-none focus:ring-2 focus:ring-rose-400"
              />
              <p className="text-[11px] text-slate-500 mt-1">
                OTP를 5번 연속 틀리면 보안을 위해 로그아웃되며, 다시 로그인해야 합니다.
              </p>
            </div>
            {error && (
              <div className="p-3 rounded-lg bg-rose-50 border border-rose-200 text-xs text-rose-800 flex gap-2">
                <AlertTriangle size={14} className="mt-0.5 shrink-0" />
                <span>{error}</span>
              </div>
            )}
            {sessionLost ? (
              <Button variant="primary" className="w-full justify-center" onClick={onSessionLost}>
                로그인 화면으로 이동
              </Button>
            ) : (
              <div className="flex gap-2 pt-3 border-t border-slate-100">
                <Button className="w-1/3 justify-center" onClick={() => setStep(2)}>
                  이전
                </Button>
                <Button
                  variant="danger"
                  className="w-2/3 justify-center"
                  onClick={handleDelete}
                  disabled={!otpValid || !keyMatches || submitting}
                  icon={<Trash2 size={13} />}
                >
                  {submitting ? '삭제 중...' : '완전 삭제 실행'}
                </Button>
              </div>
            )}
          </div>
        )}

        {step === 4 && deleted && (
          <div className="space-y-4">
            <div className="p-3 rounded-lg bg-emerald-50 border border-emerald-200 text-xs text-emerald-800 flex gap-2">
              <CheckCircle2 size={14} className="mt-0.5 shrink-0" />
              <span>프로젝트 '{project.projectKey}'을(를) 완전히 삭제했습니다.</span>
            </div>
            <div className="border border-slate-200 rounded-lg divide-y divide-slate-100 text-xs max-h-48 overflow-y-auto">
              {Object.entries(deleted).map(([table, count]) => (
                <div key={table} className="flex justify-between px-3 py-1.5">
                  <span className="font-mono text-slate-600">{table}</span>
                  <span className="font-mono font-bold text-slate-900">{count.toLocaleString()}건 삭제</span>
                </div>
              ))}
            </div>
            <Button className="w-full justify-center" onClick={onClose}>
              닫기
            </Button>
          </div>
        )}
      </div>
    </div>
  );
};
