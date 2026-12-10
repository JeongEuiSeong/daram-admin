import React, { useEffect, useState } from 'react';
import { ProjectSummary, UserSummary } from '../types';
import {
  ApiError,
  archiveProject,
  createProject,
  fetchAdminProjects,
  fetchUsers,
  restoreProject,
  updateProject,
} from '../api/client';
import { ProjectDeleteWizard } from '../components/ProjectDeleteWizard';
import { SdkClientPanel } from '../components/SdkClientPanel';
import { AlertTriangle, Archive, Check, FolderKanban, KeyRound, Pencil, Plus, RotateCcw, Trash2, X } from 'lucide-react';

interface Props {
  /** 프로젝트 목록 변경 후 헤더 선택기 갱신 */
  onChanged: () => void;
  onSessionLost: () => void;
}

const KEY_PATTERN = /^[a-z0-9][a-z0-9-]{2,63}$/;
const DAY_MS = 24 * 60 * 60 * 1000;

const fmt = (iso?: string | null) => (iso ? new Date(iso).toLocaleString('ko-KR') : '-');

/** 영구 삭제 가능 시각까지 남은 기간 (이미 지났으면 null) */
const remainingUntil = (iso?: string | null): string | null => {
  if (!iso) return null;
  const ms = new Date(iso).getTime() - Date.now();
  if (ms <= 0) return null;
  const days = Math.floor(ms / DAY_MS);
  const hours = Math.ceil((ms % DAY_MS) / (60 * 60 * 1000));
  return days > 0 ? `${days}일 ${hours}시간 후 삭제 가능` : `${hours}시간 후 삭제 가능`;
};

export const ProjectManagementPage: React.FC<Props> = ({ onChanged, onSessionLost }) => {
  const [projects, setProjects] = useState<ProjectSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [msg, setMsg] = useState<{ type: 'success' | 'error'; text: string } | null>(null);

  const [modal, setModal] = useState<{ mode: 'create' } | { mode: 'edit'; project: ProjectSummary } | null>(null);
  const [formKey, setFormKey] = useState('');
  const [formName, setFormName] = useState('');
  const [formDesc, setFormDesc] = useState('');
  const [formOperatorId, setFormOperatorId] = useState<string>('');
  const [candidates, setCandidates] = useState<UserSummary[]>([]);
  const [saving, setSaving] = useState(false);

  const [deleteTarget, setDeleteTarget] = useState<ProjectSummary | null>(null);
  const [sdkTarget, setSdkTarget] = useState<ProjectSummary | null>(null);

  const handleError = (e: any) => {
    if (e instanceof ApiError && e.status === 401) {
      onSessionLost();
      return;
    }
    setMsg({ type: 'error', text: e.message });
  };

  const load = async () => {
    setLoading(true);
    try {
      setProjects(await fetchAdminProjects());
    } catch (e: any) {
      handleError(e);
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    load();
  }, []);

  const openCreate = () => {
    setFormKey('');
    setFormName('');
    setFormDesc('');
    setFormOperatorId('');
    setModal({ mode: 'create' });
    fetchUsers().then((us) => setCandidates(us.filter((u) => u.role !== 'SUPER_ADMIN' && u.status === 'ACTIVE')));
  };

  const openEdit = (p: ProjectSummary) => {
    setFormKey(p.projectKey);
    setFormName(p.name);
    setFormDesc(p.description ?? '');
    setModal({ mode: 'edit', project: p });
  };

  const keyError =
    modal?.mode === 'create' && formKey && !KEY_PATTERN.test(formKey)
      ? '소문자/숫자/하이픈, 3~64자, 영문 소문자 또는 숫자로 시작해야 합니다.'
      : null;

  const handleSave = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!modal || saving) return;
    setSaving(true);
    setMsg(null);
    try {
      if (modal.mode === 'create') {
        if (!KEY_PATTERN.test(formKey)) return;
        await createProject({
          projectKey: formKey,
          name: formName.trim(),
          description: formDesc.trim() || undefined,
          initialOperatorUserId: formOperatorId ? Number(formOperatorId) : null,
        });
        setMsg({ type: 'success', text: `프로젝트 '${formKey}'가 등록되었습니다.` });
      } else {
        await updateProject(modal.project.projectKey, { name: formName.trim(), description: formDesc.trim() || undefined });
        setMsg({ type: 'success', text: `프로젝트 '${modal.project.projectKey}'가 수정되었습니다.` });
      }
      setModal(null);
      await load();
      onChanged();
    } catch (e: any) {
      handleError(e);
    } finally {
      setSaving(false);
    }
  };

  const handleArchive = async (p: ProjectSummary) => {
    if (!window.confirm(`프로젝트 '${p.projectKey}'를 보관하시겠습니까?\n보관 후에는 운영 화면에서 선택할 수 없으며, 7일 경과 후 영구 삭제할 수 있습니다.`)) return;
    setMsg(null);
    try {
      await archiveProject(p.projectKey);
      setMsg({ type: 'success', text: `프로젝트 '${p.projectKey}'가 보관되었습니다.` });
      await load();
      onChanged();
    } catch (e: any) {
      handleError(e);
    }
  };

  const handleRestore = async (p: ProjectSummary) => {
    if (!window.confirm(`프로젝트 '${p.projectKey}'를 복구하시겠습니까?`)) return;
    setMsg(null);
    try {
      await restoreProject(p.projectKey);
      setMsg({ type: 'success', text: `프로젝트 '${p.projectKey}'가 복구되었습니다.` });
      await load();
      onChanged();
    } catch (e: any) {
      handleError(e);
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h2 className="text-xl font-bold text-slate-900 flex items-center gap-2">
            <FolderKanban size={20} className="text-indigo-600" />
            프로젝트 관리
          </h2>
          <p className="text-sm text-slate-500">
            프로젝트 등록/수정, 보관/복구, 7일 경과 후 영구 삭제(키 확인 + OTP 재인증)를 수행합니다. 최고관리자 전용.
          </p>
        </div>
        <button
          onClick={openCreate}
          className="px-4 py-2 bg-indigo-600 hover:bg-indigo-700 text-white rounded-lg text-xs font-bold flex items-center gap-1.5 shadow-sm"
        >
          <Plus size={15} />
          프로젝트 등록
        </button>
      </div>

      {msg && (
        <div
          className={`p-4 rounded-xl flex items-center justify-between text-xs font-medium border ${
            msg.type === 'success' ? 'bg-emerald-50 text-emerald-800 border-emerald-200' : 'bg-rose-50 text-rose-800 border-rose-200'
          }`}
        >
          <div className="flex items-center gap-2">
            {msg.type === 'success' ? <Check size={16} /> : <AlertTriangle size={16} />}
            <span>{msg.text}</span>
          </div>
          <button onClick={() => setMsg(null)} className="text-slate-400 hover:text-slate-600">
            <X size={14} />
          </button>
        </div>
      )}

      <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
        <table className="w-full text-left text-xs">
          <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
            <tr>
              <th className="px-6 py-3.5">프로젝트 키</th>
              <th className="px-6 py-3.5">이름</th>
              <th className="px-6 py-3.5">상태</th>
              <th className="px-6 py-3.5">멤버 수</th>
              <th className="px-6 py-3.5">생성일</th>
              <th className="px-6 py-3.5">보관일</th>
              <th className="px-6 py-3.5 text-right">작업</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 text-slate-700">
            {loading && (
              <tr>
                <td colSpan={7} className="px-6 py-6 text-center text-slate-400">
                  불러오는 중...
                </td>
              </tr>
            )}
            {!loading && projects.length === 0 && (
              <tr>
                <td colSpan={7} className="px-6 py-6 text-center text-slate-400">
                  등록된 프로젝트가 없습니다.
                </td>
              </tr>
            )}
            {projects.map((p) => {
              const archived = p.status === 'ARCHIVED';
              const remaining = archived ? remainingUntil(p.permanentDeleteAvailableAt) : null;
              return (
                <tr key={p.projectKey} className="hover:bg-slate-50">
                  <td className="px-6 py-4 font-mono font-bold text-slate-900">{p.projectKey}</td>
                  <td className="px-6 py-4">{p.name}</td>
                  <td className="px-6 py-4">
                    <span
                      className={`text-[11px] font-bold px-2.5 py-0.5 rounded-full border ${
                        archived ? 'bg-amber-50 text-amber-700 border-amber-200' : 'bg-emerald-50 text-emerald-700 border-emerald-200'
                      }`}
                    >
                      {p.status}
                    </span>
                  </td>
                  <td className="px-6 py-4 font-mono">{p.memberCount}</td>
                  <td className="px-6 py-4 font-mono text-[11px] text-slate-500">{fmt(p.createdAt)}</td>
                  <td className="px-6 py-4 font-mono text-[11px] text-slate-500">
                    {fmt(p.archivedAt)}
                    {remaining && <div className="text-amber-700 font-sans font-semibold mt-0.5">{remaining}</div>}
                  </td>
                  <td className="px-6 py-4">
                    <div className="flex items-center justify-end gap-1.5">
                      <button
                        onClick={() => setSdkTarget(p)}
                        className="p-1.5 text-slate-500 hover:text-indigo-600 hover:bg-slate-100 rounded-lg"
                        title="SDK 클라이언트"
                      >
                        <KeyRound size={14} />
                      </button>
                      <button
                        onClick={() => openEdit(p)}
                        className="p-1.5 text-slate-500 hover:text-indigo-600 hover:bg-slate-100 rounded-lg"
                        title="수정"
                      >
                        <Pencil size={14} />
                      </button>
                      {archived ? (
                        <>
                          <button
                            onClick={() => handleRestore(p)}
                            className="px-2.5 py-1 bg-emerald-600 hover:bg-emerald-700 text-white rounded-lg font-bold text-xs flex items-center gap-1"
                          >
                            <RotateCcw size={12} />
                            복구
                          </button>
                          <button
                            onClick={() => setDeleteTarget(p)}
                            disabled={!!remaining}
                            title={remaining ?? '영구 삭제'}
                            className="px-2.5 py-1 bg-rose-600 hover:bg-rose-700 disabled:bg-slate-300 disabled:cursor-not-allowed text-white rounded-lg font-bold text-xs flex items-center gap-1"
                          >
                            <Trash2 size={12} />
                            영구 삭제
                          </button>
                        </>
                      ) : (
                        <button
                          onClick={() => handleArchive(p)}
                          className="px-2.5 py-1 bg-amber-600 hover:bg-amber-700 text-white rounded-lg font-bold text-xs flex items-center gap-1"
                        >
                          <Archive size={12} />
                          보관
                        </button>
                      )}
                    </div>
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>

      {modal && (
        <div className="fixed inset-0 bg-slate-900/60 backdrop-blur-sm z-50 flex items-center justify-center p-4">
          <div className="bg-white rounded-2xl max-w-md w-full p-6 shadow-2xl border border-slate-200">
            <h3 className="text-base font-bold text-slate-900 mb-4 flex items-center gap-2">
              <FolderKanban size={18} className="text-indigo-600" />
              {modal.mode === 'create' ? '프로젝트 등록' : '프로젝트 수정'}
            </h3>
            <form onSubmit={handleSave} className="space-y-4">
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">프로젝트 키 *</label>
                <input
                  type="text"
                  value={formKey}
                  onChange={(e) => setFormKey(e.target.value)}
                  disabled={modal.mode === 'edit'}
                  required
                  placeholder="예: billing-service"
                  className="w-full px-3 py-2 border border-slate-200 rounded-xl text-xs font-mono focus:outline-none focus:ring-2 focus:ring-indigo-500 disabled:bg-slate-100 disabled:text-slate-500"
                />
                {keyError ? (
                  <p className="text-[10px] text-rose-600 mt-1">{keyError}</p>
                ) : (
                  <p className="text-[10px] text-slate-400 mt-1">
                    {modal.mode === 'edit' ? '프로젝트 키는 생성 후 변경할 수 없습니다.' : '소문자/숫자/하이픈, 3~64자. 생성 후 변경 불가.'}
                  </p>
                )}
              </div>
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">이름 *</label>
                <input
                  type="text"
                  value={formName}
                  onChange={(e) => setFormName(e.target.value)}
                  required
                  className="w-full px-3 py-2 border border-slate-200 rounded-xl text-xs focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">설명</label>
                <textarea
                  value={formDesc}
                  onChange={(e) => setFormDesc(e.target.value)}
                  rows={2}
                  className="w-full px-3 py-2 border border-slate-200 rounded-xl text-xs focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>
              {modal.mode === 'create' && (
                <div>
                  <label className="block text-xs font-bold text-slate-700 mb-1">초기 운영자 (선택)</label>
                  <select
                    value={formOperatorId}
                    onChange={(e) => setFormOperatorId(e.target.value)}
                    className="w-full px-3 py-2 border border-slate-200 rounded-xl text-xs bg-slate-50 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                  >
                    <option value="">지정 안 함</option>
                    {candidates.map((u) => (
                      <option key={u.id} value={u.id}>
                        {u.username}
                      </option>
                    ))}
                  </select>
                </div>
              )}
              <div className="flex gap-2 pt-3 border-t border-slate-100">
                <button
                  type="button"
                  onClick={() => setModal(null)}
                  className="w-1/3 py-2.5 bg-slate-100 hover:bg-slate-200 text-slate-700 rounded-xl text-xs font-bold"
                >
                  취소
                </button>
                <button
                  type="submit"
                  disabled={saving || !!keyError}
                  className="w-2/3 py-2.5 bg-indigo-600 hover:bg-indigo-700 disabled:bg-slate-300 text-white rounded-xl text-xs font-bold"
                >
                  {modal.mode === 'create' ? '등록' : '저장'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {sdkTarget && (
        <SdkClientPanel
          projectKey={sdkTarget.projectKey}
          archived={sdkTarget.status === 'ARCHIVED'}
          onClose={() => setSdkTarget(null)}
          onSessionLost={onSessionLost}
        />
      )}

      {deleteTarget && (
        <ProjectDeleteWizard
          project={deleteTarget}
          onClose={() => setDeleteTarget(null)}
          onDeleted={() => {
            load();
            onChanged();
          }}
          onSessionLost={onSessionLost}
        />
      )}
    </div>
  );
};
