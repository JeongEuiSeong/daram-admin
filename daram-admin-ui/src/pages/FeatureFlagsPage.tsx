import React, { useEffect, useState } from 'react';
import { EnvironmentType, FeatureFlag, ConfigurationSnapshot } from '../types';
import { fetchDraft, saveDraft } from '../api/client';
import {
  Flag,
  Users,
  Percent,
  CheckCircle,
  XCircle,
  Plus,
  Edit2,
  Trash2,
  Power,
  ShieldAlert,
  AlertTriangle,
  Check,
  X,
} from 'lucide-react';

interface FeatureFlagsProps {
  projectKey: string;
  envType: EnvironmentType;
  canWrite: boolean;
  operator: string;
}

export const FeatureFlagsPage: React.FC<FeatureFlagsProps> = ({
  projectKey,
  envType,
  canWrite,
  operator,
}) => {
  const [snapshot, setSnapshot] = useState<ConfigurationSnapshot | null>(null);
  const [flags, setFlags] = useState<FeatureFlag[]>([]);
  const [loading, setLoading] = useState(true);
  const [actionMsg, setActionMsg] = useState<{ type: 'success' | 'error'; text: string } | null>(null);

  // Modal State
  const [showModal, setShowModal] = useState(false);
  const [isEditing, setIsEditing] = useState(false);
  const [formFlagKey, setFormFlagKey] = useState('');
  const [formName, setFormName] = useState('');
  const [formDesc, setFormDesc] = useState('');
  const [formEnabled, setFormEnabled] = useState(true);
  const [formRollout, setFormRollout] = useState(100);
  const [formTargetedUsers, setFormTargetedUsers] = useState('');

  const loadData = async () => {
    setLoading(true);
    try {
      const draft = await fetchDraft(projectKey, envType);
      if (draft && typeof draft.contentJson === 'string') {
        const parsed: ConfigurationSnapshot = JSON.parse(draft.contentJson);
        setSnapshot(parsed);
        setFlags(Array.isArray(parsed.featureFlags) ? parsed.featureFlags : []);
      } else {
        setSnapshot(null);
        setFlags([]);
      }
    } catch (err) {
      setFlags([]);
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadData();
  }, [projectKey, envType]);

  const saveUpdatedFlags = async (updatedFlags: FeatureFlag[], successMessage: string) => {
    if (!canWrite) {
      setActionMsg({ type: 'error', text: '수정 권한이 없습니다. (읽기 전용 그룹)' });
      return;
    }
    setActionMsg(null);
    try {
      const currentSnap: ConfigurationSnapshot = snapshot || {
        projectId: projectKey,
        environment: envType,
        externalSystems: [],
        featureFlags: [],
        systemPolicies: [],
      };
      const newSnap: ConfigurationSnapshot = {
        ...currentSnap,
        featureFlags: updatedFlags,
      };
      await saveDraft(projectKey, envType, newSnap, operator);
      setSnapshot(newSnap);
      setFlags(updatedFlags);
      setActionMsg({ type: 'success', text: successMessage });
    } catch (err: any) {
      setActionMsg({ type: 'error', text: '저장 실패: ' + (err.message || err) });
    }
  };

  // Open Add Modal
  const handleOpenAdd = () => {
    if (!canWrite) return;
    setIsEditing(false);
    setFormFlagKey('');
    setFormName('');
    setFormDesc('');
    setFormEnabled(true);
    setFormRollout(100);
    setFormTargetedUsers('');
    setShowModal(true);
  };

  // Open Edit Modal
  const handleOpenEdit = (flag: FeatureFlag) => {
    if (!canWrite) return;
    setIsEditing(true);
    setFormFlagKey(flag.flagKey);
    setFormName(flag.name);
    setFormDesc(flag.description || '');
    setFormEnabled(flag.enabled);
    setFormRollout(flag.rolloutPercentage ?? 100);
    setFormTargetedUsers((flag.targetedUserIds || []).join(', '));
    setShowModal(true);
  };

  // Form Submit (Create or Update)
  const handleSubmitForm = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canWrite) return;

    const targetedList = formTargetedUsers
      .split(',')
      .map((s) => s.trim())
      .filter((s) => s.length > 0);

    let updatedList: FeatureFlag[];
    if (isEditing) {
      updatedList = flags.map((f) =>
        f.flagKey === formFlagKey
          ? {
              ...f,
              name: formName,
              description: formDesc,
              enabled: formEnabled,
              rolloutPercentage: Number(formRollout),
              targetedUserIds: targetedList,
            }
          : f
      );
    } else {
      if (flags.some((f) => f.flagKey === formFlagKey)) {
        setActionMsg({ type: 'error', text: `이미 존재하는 플래그 키('${formFlagKey}')입니다.` });
        return;
      }
      const newFlag: FeatureFlag = {
        flagKey: formFlagKey.trim(),
        name: formName.trim(),
        description: formDesc.trim(),
        enabled: formEnabled,
        rolloutPercentage: Number(formRollout),
        targetedUserIds: targetedList,
      };
      updatedList = [...flags, newFlag];
    }

    await saveUpdatedFlags(
      updatedList,
      isEditing ? `'${formName}' 플래그 설정이 수정되었습니다.` : `새 플래그 '${formName}'가 등록되었습니다.`
    );
    setShowModal(false);
  };

  // One-click Toggle Kill-Switch
  const handleToggle = async (flag: FeatureFlag) => {
    if (!canWrite) return;
    const nextState = !flag.enabled;
    const updated = flags.map((f) => (f.flagKey === flag.flagKey ? { ...f, enabled: nextState } : f));
    await saveUpdatedFlags(
      updated,
      `플래그 '${flag.name}'가 ${nextState ? 'ACTIVE' : 'KILL-SWITCHED'} 상태로 전환되었습니다.`
    );
  };

  // Delete Flag
  const handleDelete = async (flag: FeatureFlag) => {
    if (!canWrite) return;
    if (!window.confirm(`정말로 플래그 '${flag.name}' (${flag.flagKey})를 삭제하시겠습니까?`)) {
      return;
    }
    const updated = flags.filter((f) => f.flagKey !== flag.flagKey);
    await saveUpdatedFlags(updated, `플래그 '${flag.name}'가 삭제되었습니다.`);
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h2 className="text-xl font-bold text-slate-900 flex items-center gap-2">
            <Flag size={20} className="text-indigo-600" />
            Feature Flags 관리
          </h2>
          <p className="text-sm text-slate-500">
            점진적 롤아웃(Canary/Percent Rollout), 화이트리스트 사용자 타깃팅, 긴급 Kill-switch를 제공합니다.
          </p>
        </div>

        <div className="flex items-center gap-2">
          {!canWrite ? (
            <span className="px-3 py-1.5 rounded-lg bg-amber-50 border border-amber-200 text-amber-800 text-xs font-semibold flex items-center gap-1.5 shadow-sm">
              <ShieldAlert size={14} className="text-amber-600" />
              읽기 전용 모드 (수정 권한 없음)
            </span>
          ) : (
            <button
              onClick={handleOpenAdd}
              className="px-4 py-2 bg-indigo-600 hover:bg-indigo-700 text-white rounded-lg text-xs font-bold flex items-center gap-1.5 shadow-sm transition-all"
            >
              <Plus size={15} />
              새 Feature Flag 등록
            </button>
          )}
        </div>
      </div>

      {actionMsg && (
        <div
          className={`p-4 rounded-xl flex items-center justify-between text-xs font-medium border ${
            actionMsg.type === 'success'
              ? 'bg-emerald-50 text-emerald-800 border-emerald-200'
              : 'bg-rose-50 text-rose-800 border-rose-200'
          }`}
        >
          <div className="flex items-center gap-2">
            {actionMsg.type === 'success' ? <Check size={16} /> : <AlertTriangle size={16} />}
            <span>{actionMsg.text}</span>
          </div>
          <button onClick={() => setActionMsg(null)} className="text-slate-400 hover:text-slate-600">
            <X size={14} />
          </button>
        </div>
      )}

      {loading ? (
        <div className="py-16 text-center text-xs text-slate-400">설정 데이터를 불러오는 중...</div>
      ) : flags.length === 0 ? (
        <div className="bg-white rounded-xl border border-dashed border-slate-300 p-12 text-center space-y-3">
          <Flag size={32} className="mx-auto text-slate-300" />
          <p className="text-sm font-semibold text-slate-600">등록된 Feature Flag가 없습니다.</p>
          <p className="text-xs text-slate-400">새로운 기능 플래그를 등록하여 점진적 릴리즈를 제어하세요.</p>
          {canWrite && (
            <button
              onClick={handleOpenAdd}
              className="mt-2 px-4 py-2 bg-indigo-600 hover:bg-indigo-700 text-white rounded-lg text-xs font-bold inline-flex items-center gap-1.5"
            >
              <Plus size={14} />
              첫 Feature Flag 등록
            </button>
          )}
        </div>
      ) : (
        <div className="grid grid-cols-1 md:grid-cols-2 gap-6">
          {flags.map((flag) => (
            <div
              key={flag.flagKey}
              className="bg-white rounded-xl border border-slate-200 p-6 shadow-sm space-y-4 hover:border-slate-300 transition-all relative group"
            >
              <div className="flex justify-between items-start">
                <div>
                  <div className="flex items-center gap-2">
                    <Flag size={16} className="text-indigo-600" />
                    <h3 className="font-bold text-slate-900 text-base">{flag.name}</h3>
                  </div>
                  <p className="font-mono text-xs text-slate-400 mt-0.5">{flag.flagKey}</p>
                </div>

                <div className="flex items-center gap-2">
                  <span
                    className={`text-xs px-2.5 py-1 rounded-full font-bold flex items-center gap-1 ${
                      flag.enabled ? 'bg-emerald-50 text-emerald-600' : 'bg-rose-50 text-rose-600'
                    }`}
                  >
                    {flag.enabled ? <CheckCircle size={14} /> : <XCircle size={14} />}
                    {flag.enabled ? 'ACTIVE' : 'KILL-SWITCHED'}
                  </span>

                  {canWrite && (
                    <button
                      onClick={() => handleToggle(flag)}
                      title={flag.enabled ? '긴급 비활성화 (Kill-switch)' : '활성화'}
                      className={`p-1.5 rounded-lg border transition-all ${
                        flag.enabled
                          ? 'border-rose-200 text-rose-600 hover:bg-rose-50'
                          : 'border-emerald-200 text-emerald-600 hover:bg-emerald-50'
                      }`}
                    >
                      <Power size={14} />
                    </button>
                  )}
                </div>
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
                    <span className="text-xs text-slate-400 italic">지정된 사용자 없음 (전체 비율 적용)</span>
                  )}
                </div>
              </div>

              {/* Action Buttons for Authorized Users */}
              {canWrite && (
                <div className="pt-3 border-t border-slate-100 flex justify-end gap-2">
                  <button
                    onClick={() => handleOpenEdit(flag)}
                    className="px-2.5 py-1.5 text-xs text-slate-600 hover:text-indigo-600 hover:bg-slate-50 border border-slate-200 rounded-lg flex items-center gap-1 font-medium transition-colors"
                  >
                    <Edit2 size={13} />
                    수정
                  </button>
                  <button
                    onClick={() => handleDelete(flag)}
                    className="px-2.5 py-1.5 text-xs text-slate-400 hover:text-rose-600 hover:bg-rose-50 border border-transparent hover:border-rose-200 rounded-lg flex items-center gap-1 font-medium transition-colors"
                  >
                    <Trash2 size={13} />
                    삭제
                  </button>
                </div>
              )}
            </div>
          ))}
        </div>
      )}

      {/* Add / Edit Modal */}
      {showModal && (
        <div className="fixed inset-0 bg-slate-900/40 backdrop-blur-sm flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-2xl max-w-lg w-full p-6 shadow-2xl border border-slate-100 space-y-4 animate-in fade-in zoom-in-95">
            <div className="flex justify-between items-center pb-3 border-b border-slate-100">
              <h3 className="font-bold text-slate-900 text-base flex items-center gap-2">
                <Flag size={18} className="text-indigo-600" />
                {isEditing ? 'Feature Flag 수정' : '새 Feature Flag 등록'}
              </h3>
              <button
                onClick={() => setShowModal(false)}
                className="text-slate-400 hover:text-slate-600 text-sm p-1 rounded-lg hover:bg-slate-100"
              >
                ✕
              </button>
            </div>

            <form onSubmit={handleSubmitForm} className="space-y-4">
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">
                  플래그 고유 식별자 (Flag Key) *
                </label>
                <input
                  type="text"
                  required
                  disabled={isEditing}
                  value={formFlagKey}
                  onChange={(e) => setFormFlagKey(e.target.value)}
                  placeholder="예: enable-new-checkout"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 font-mono focus:outline-none focus:ring-2 focus:ring-indigo-500 disabled:opacity-60 disabled:cursor-not-allowed"
                />
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">플래그 이름 *</label>
                <input
                  type="text"
                  required
                  value={formName}
                  onChange={(e) => setFormName(e.target.value)}
                  placeholder="예: 신규 원클릭 체크아웃 활성화"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">설명</label>
                <input
                  type="text"
                  value={formDesc}
                  onChange={(e) => setFormDesc(e.target.value)}
                  placeholder="예: 신규 결제 게이트웨이 전환을 위한 점진적 롤아웃 플래그"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              <div className="grid grid-cols-2 gap-4">
                <div>
                  <label className="block text-xs font-bold text-slate-700 mb-1">
                    롤아웃 비율 ({formRollout}%) *
                  </label>
                  <input
                    type="range"
                    min="0"
                    max="100"
                    step="5"
                    value={formRollout}
                    onChange={(e) => setFormRollout(Number(e.target.value))}
                    className="w-full accent-indigo-600 cursor-pointer"
                  />
                </div>

                <div>
                  <label className="block text-xs font-bold text-slate-700 mb-1">초기 활성화 상태</label>
                  <select
                    value={formEnabled ? 'true' : 'false'}
                    onChange={(e) => setFormEnabled(e.target.value === 'true')}
                    className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500 font-semibold"
                  >
                    <option value="true">ACTIVE (활성화)</option>
                    <option value="false">KILL-SWITCHED (비활성화)</option>
                  </select>
                </div>
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">
                  화이트리스트 사용자 ID (쉼표로 구분)
                </label>
                <input
                  type="text"
                  value={formTargetedUsers}
                  onChange={(e) => setFormTargetedUsers(e.target.value)}
                  placeholder="예: user_101, user_102, tester_qa"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 font-mono focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
                <p className="text-[10px] text-slate-400 mt-1">
                  지정된 사용자는 롤아웃 비율과 상관없이 플래그가 우선 적용됩니다.
                </p>
              </div>

              <div className="pt-3 flex justify-end gap-2 border-t border-slate-100">
                <button
                  type="button"
                  onClick={() => setShowModal(false)}
                  className="px-4 py-2 text-xs font-bold text-slate-600 hover:bg-slate-100 rounded-xl"
                >
                  취소
                </button>
                <button
                  type="submit"
                  className="px-4 py-2 bg-indigo-600 hover:bg-indigo-700 text-white rounded-xl text-xs font-bold shadow-lg shadow-indigo-600/30"
                >
                  {isEditing ? '변경사항 저장' : '플래그 등록'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
};
