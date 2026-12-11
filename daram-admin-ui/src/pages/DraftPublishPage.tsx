import React, { useEffect, useState } from 'react';
import { DraftEntity, EnvironmentType, SnapshotEntity } from '../types';
import {
  fetchDraft,
  fetchLatestSnapshot,
  validateDraft,
  requestApproval,
  approveDraft,
  rejectDraft,
  publishSnapshot,
} from '../api/client';
import { CheckCircle2, AlertCircle, Send, Check, X, ShieldAlert, Sparkles } from 'lucide-react';
import { ConfigDiffView, hasConfigChanges } from '../components/ConfigDiffView';
import { PolicyRemovalWarning } from '../components/PolicyRemovalWarning';

type Baseline =
  | { state: 'loading' }
  | { state: 'ready'; snapshot: SnapshotEntity | null }
  | { state: 'error'; message: string };

interface DraftPublishProps {
  projectKey: string;
  envType: EnvironmentType;
  currentUsername: string;
  canWrite?: boolean;
}

export const DraftPublishPage: React.FC<DraftPublishProps> = ({ projectKey, envType, currentUsername, canWrite = true }) => {
  const [draft, setDraft] = useState<DraftEntity | null>(null);
  const [loading, setLoading] = useState(true);
  const [actionMsg, setActionMsg] = useState<{ type: 'success' | 'error'; text: string } | null>(null);
  const [baseline, setBaseline] = useState<Baseline>({ state: 'loading' });
  const [rejecting, setRejecting] = useState(false);
  const [rejectReason, setRejectReason] = useState('');

  const loadDraft = () => {
    setLoading(true);
    fetchDraft(projectKey, envType)
      .then(setDraft)
      .catch(() => setDraft(null))
      .finally(() => setLoading(false));
    // 변경 요약의 비교 기준: 현재 배포 중인 최신 스냅샷
    setBaseline({ state: 'loading' });
    fetchLatestSnapshot(projectKey, envType)
      .then((snapshot) => setBaseline({ state: 'ready', snapshot }))
      .catch((e: any) => setBaseline({ state: 'error', message: e.message }));
  };

  useEffect(() => {
    setRejecting(false);
    setRejectReason('');
    loadDraft();
  }, [projectKey, envType]);

  // 요청자(작성자) 본인은 승인/반려할 수 없다 (4-eyes 원칙)
  const sameUser = (a?: string | null, b?: string | null) =>
    !!a && !!b && a.toLowerCase() === b.toLowerCase();
  const isRequester = !!draft && (sameUser(draft.createdBy, currentUsername) || sameUser(draft.requestedBy, currentUsername));

  const handleValidate = async () => {
    setActionMsg(null);
    try {
      const result = await validateDraft(projectKey, envType);
      if (result.valid) {
        setActionMsg({ type: 'success', text: '정적 검증(Static Validation)을 완벽히 통과했습니다!' });
      } else {
        setActionMsg({ type: 'error', text: '검증 실패: ' + result.errors.join(', ') });
      }
      loadDraft();
    } catch (e: any) {
      setActionMsg({ type: 'error', text: e.message });
    }
  };

  const handleRequestApproval = async () => {
    setActionMsg(null);
    try {
      await requestApproval(projectKey, envType);
      setActionMsg({ type: 'success', text: 'PROD 배포 승인 요청이 제출되었습니다.' });
      loadDraft();
    } catch (e: any) {
      setActionMsg({ type: 'error', text: e.message });
    }
  };

  const handleApprove = async () => {
    setActionMsg(null);
    try {
      await approveDraft(projectKey, envType);
      setActionMsg({ type: 'success', text: '승인이 완료되었습니다. 이제 Publish 할 수 있습니다.' });
      loadDraft();
    } catch (e: any) {
      setActionMsg({ type: 'error', text: e.message });
    }
  };

  const handleReject = async () => {
    const reason = rejectReason.trim();
    if (!reason) return;
    setActionMsg(null);
    try {
      await rejectDraft(projectKey, envType, reason);
      setActionMsg({ type: 'error', text: `배포가 반려되었습니다. (사유: ${reason})` });
      setRejecting(false);
      setRejectReason('');
      loadDraft();
    } catch (e: any) {
      setActionMsg({ type: 'error', text: e.message });
    }
  };

  // 배포된 스냅샷과 내용이 같으면 Publish 해도 바뀌는 것이 없으므로 버튼을 비활성화
  const noChanges =
    !!draft && baseline.state === 'ready' && !hasConfigChanges(baseline.snapshot?.contentJson ?? null, draft.contentJson);

  const handlePublish = async () => {
    setActionMsg(null);
    try {
      const snap = await publishSnapshot(projectKey, envType);
      setActionMsg({
        type: 'success',
        text: `불변 스냅샷 v${snap.version} (ID: ${snap.snapshotId}) 배포 및 Outbox 이벤트 발행이 완료되었습니다!`,
      });
      loadDraft();
    } catch (e: any) {
      setActionMsg({ type: 'error', text: e.message });
    }
  };

  const statusBadge = (status: string) => {
    switch (status) {
      case 'DRAFT':
        return <span className="bg-slate-100 text-slate-700 font-bold px-2.5 py-1 rounded-full text-xs">DRAFT</span>;
      case 'VALIDATED':
        return <span className="bg-emerald-100 text-emerald-700 font-bold px-2.5 py-1 rounded-full text-xs">VALIDATED</span>;
      case 'PENDING_APPROVAL':
        return <span className="bg-amber-100 text-amber-800 font-bold px-2.5 py-1 rounded-full text-xs">PENDING APPROVAL</span>;
      case 'APPROVED':
        return <span className="bg-blue-100 text-blue-800 font-bold px-2.5 py-1 rounded-full text-xs">APPROVED</span>;
      case 'REJECTED':
      case 'VALIDATION_FAILED':
        return <span className="bg-rose-100 text-rose-800 font-bold px-2.5 py-1 rounded-full text-xs">{status}</span>;
      case 'PUBLISHED':
        return <span className="bg-indigo-100 text-indigo-800 font-bold px-2.5 py-1 rounded-full text-xs">PUBLISHED</span>;
      default:
        return <span>{status}</span>;
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h2 className="text-xl font-bold text-slate-900">설정 Draft & 거버넌스 배포 파이프라인</h2>
          <p className="text-sm text-slate-500">
            Draft 검증 → (PROD 승인 워크플로) → Immutable Snapshot Publish 과정을 관리합니다.
          </p>
        </div>
        {!canWrite && (
          <span className="px-3 py-1.5 rounded-lg bg-amber-50 border border-amber-200 text-amber-800 text-xs font-semibold flex items-center gap-1.5 shadow-sm">
            <ShieldAlert size={14} className="text-amber-600" />
            읽기 전용 모드 (조회 권한만 있습니다)
          </span>
        )}
      </div>

      {actionMsg && (
        <div
          className={`p-4 rounded-xl flex items-center gap-3 text-sm ${
            actionMsg.type === 'success' ? 'bg-emerald-50 text-emerald-800 border border-emerald-200' : 'bg-rose-50 text-rose-800 border border-rose-200'
          }`}
        >
          {actionMsg.type === 'success' ? <CheckCircle2 size={18} /> : <AlertCircle size={18} />}
          <span>{actionMsg.text}</span>
        </div>
      )}

      {draft ? (
        <div className="bg-white rounded-xl border border-slate-200 p-6 shadow-sm space-y-6">
          <div className="flex justify-between items-center pb-4 border-b border-slate-100">
            <div className="flex items-center gap-3">
              <span className="text-sm font-semibold text-slate-600">현재 상태:</span>
              {statusBadge(draft.status)}
              <span className="text-xs text-slate-400 font-mono">
                작성자: <b className="text-slate-700">{draft.createdBy}</b>
              </span>
              {draft.requestedBy && (
                <span className="text-xs text-slate-400 font-mono">
                  요청자: <b className="text-slate-700">{draft.requestedBy}</b>
                </span>
              )}
              {draft.approvedBy && (
                <span className="text-xs text-slate-400 font-mono">
                  승인자: <b className="text-slate-700">{draft.approvedBy}</b>
                </span>
              )}
            </div>

            {/* Pipeline Action Buttons */}
            {canWrite && (
              <div className="flex items-center gap-2">
                <button
                  onClick={handleValidate}
                  className="px-3.5 py-1.5 rounded-lg border border-slate-300 text-slate-700 hover:bg-slate-50 text-xs font-semibold flex items-center gap-1.5"
                >
                  <Sparkles size={14} className="text-indigo-600" />
                  정적 검증 실행
                </button>

                {envType === 'PROD' && draft.status === 'VALIDATED' && (
                  <button
                    onClick={handleRequestApproval}
                    className="px-3.5 py-1.5 rounded-lg bg-amber-600 hover:bg-amber-700 text-white text-xs font-semibold flex items-center gap-1.5 shadow-sm"
                  >
                    <Send size={14} />
                    PROD 승인 요청
                  </button>
                )}

                {envType === 'PROD' && draft.status === 'PENDING_APPROVAL' && (
                  <>
                    <button
                      onClick={handleApprove}
                      disabled={isRequester}
                      title={isRequester ? '작성자 또는 승인 요청자는 승인·반려할 수 없습니다' : undefined}
                      className="px-3.5 py-1.5 rounded-lg bg-emerald-600 hover:bg-emerald-700 disabled:bg-slate-300 disabled:shadow-none disabled:cursor-not-allowed text-white text-xs font-semibold flex items-center gap-1.5 shadow-sm"
                    >
                      <Check size={14} />
                      승인 (Approve)
                    </button>
                    <button
                      onClick={() => setRejecting(true)}
                      disabled={rejecting || isRequester}
                      title={isRequester ? '작성자 또는 승인 요청자는 승인·반려할 수 없습니다' : undefined}
                      className="px-3.5 py-1.5 rounded-lg bg-rose-600 hover:bg-rose-700 disabled:opacity-50 text-white text-xs font-semibold flex items-center gap-1.5 shadow-sm"
                    >
                      <X size={14} />
                      반려 (Reject)
                    </button>
                  </>
                )}

                {((envType !== 'PROD' && (draft.status === 'VALIDATED' || draft.status === 'APPROVED')) ||
                  (envType === 'PROD' && draft.status === 'APPROVED')) && (
                  <button
                    onClick={handlePublish}
                    disabled={noChanges}
                    title={noChanges ? '배포된 스냅샷과 동일하여 배포할 변경 사항이 없습니다.' : undefined}
                    className="px-4 py-1.5 rounded-lg bg-indigo-600 hover:bg-indigo-700 disabled:bg-slate-300 disabled:shadow-none disabled:cursor-not-allowed text-white text-xs font-bold flex items-center gap-1.5 shadow-md shadow-indigo-500/20"
                  >
                    <Send size={14} />
                    불변 스냅샷 Publish
                  </button>
                )}
              </div>
            )}
          </div>

          {canWrite && isRequester && draft.status === 'PENDING_APPROVAL' && envType === 'PROD' && (
            <p className="text-xs text-amber-700 bg-amber-50 border border-amber-200 rounded-lg px-3 py-2">
              작성자 또는 승인 요청자는 승인·반려할 수 없습니다. 같은 프로젝트의 다른 운영자 또는 최고관리자가 승인/반려해야 합니다.
            </p>
          )}

          {rejecting && (
            <div className="p-4 bg-rose-50 border border-rose-200 rounded-lg space-y-2">
              <label htmlFor="reject-reason" className="block text-xs font-semibold text-rose-800">
                반려 사유 (필수) — 작성자에게 전달되고 감사 로그에 기록됩니다.
              </label>
              <textarea
                id="reject-reason"
                autoFocus
                rows={3}
                maxLength={500}
                value={rejectReason}
                onChange={(e) => setRejectReason(e.target.value)}
                placeholder="예: PG 결제 API readTimeout 15초는 과도합니다. 기존 4초를 유지해 주세요."
                className="w-full rounded-md border border-rose-200 bg-white p-2 text-xs focus:outline-none focus:ring-2 focus:ring-rose-300"
              />
              <div className="flex justify-end gap-2">
                <button
                  onClick={() => {
                    setRejecting(false);
                    setRejectReason('');
                  }}
                  className="px-3 py-1.5 rounded-lg border border-slate-300 bg-white text-slate-700 hover:bg-slate-50 text-xs font-semibold"
                >
                  취소
                </button>
                <button
                  onClick={handleReject}
                  disabled={!rejectReason.trim()}
                  className="px-3 py-1.5 rounded-lg bg-rose-600 hover:bg-rose-700 disabled:opacity-50 disabled:cursor-not-allowed text-white text-xs font-semibold"
                >
                  반려 확정
                </button>
              </div>
            </div>
          )}

          {draft.validationError && (
            <div className="p-3 bg-rose-50 border border-rose-200 rounded-lg text-xs text-rose-700 flex items-start gap-2">
              <ShieldAlert size={16} className="shrink-0 mt-0.5" />
              <div>
                <p className="font-semibold">검증 또는 승인 거부 사유:</p>
                <p className="mt-0.5">{draft.validationError}</p>
              </div>
            </div>
          )}

          {baseline.state === 'loading' ? (
            <p className="text-xs text-slate-400">배포된 스냅샷과 비교하는 중...</p>
          ) : baseline.state === 'error' ? (
            <div className="space-y-2">
              <div className="p-3 rounded-lg border border-amber-200 bg-amber-50 text-xs text-amber-800">
                비교 기준(최신 배포 스냅샷)을 불러오지 못해 변경 요약을 표시할 수 없습니다: {baseline.message}
              </div>
              <pre className="bg-slate-900 text-slate-200 p-4 rounded-lg text-xs font-mono max-h-[420px] overflow-auto">
                {draft.contentJson}
              </pre>
            </div>
          ) : (
            <div className="space-y-3">
              <PolicyRemovalWarning
                projectKey={projectKey}
                envType={envType}
                publishedJson={baseline.snapshot?.contentJson ?? null}
                draftJson={draft.contentJson}
              />
              <ConfigDiffView
                publishedJson={baseline.snapshot?.contentJson ?? null}
                publishedVersion={baseline.snapshot?.version}
                draftJson={draft.contentJson}
              />
            </div>
          )}
        </div>
      ) : (
        <div className="bg-white p-12 text-center rounded-xl border border-slate-200 text-slate-400 text-sm">
          현재 등록된 Draft 설정이 없습니다.
        </div>
      )}
    </div>
  );
};
