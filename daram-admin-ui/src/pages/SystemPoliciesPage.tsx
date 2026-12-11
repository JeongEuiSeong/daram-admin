import React, { useEffect, useState } from 'react';
import { EnvironmentType, SystemPolicy, ConfigurationSnapshot, PolicyUsageResponse } from '../types';
import { fetchDraft, saveDraft, fetchPolicyUsage } from '../api/client';
import { PolicyUsagePanel } from '../components/PolicyUsagePanel';
import { clientsUsingPolicy } from '../utils/policyUsage';
import {
  FileCode2,
  Check,
  Plus,
  Edit2,
  Trash2,
  ShieldAlert,
  AlertTriangle,
  X,
  Sliders,
} from 'lucide-react';

interface SystemPoliciesProps {
  projectKey: string;
  envType: EnvironmentType;
  canWrite: boolean;
}

export const SystemPoliciesPage: React.FC<SystemPoliciesProps> = ({
  projectKey,
  envType,
  canWrite,
}) => {
  const [snapshot, setSnapshot] = useState<ConfigurationSnapshot | null>(null);
  const [policies, setPolicies] = useState<SystemPolicy[]>([]);
  const [loading, setLoading] = useState(true);
  const [actionMsg, setActionMsg] = useState<{ type: 'success' | 'error'; text: string } | null>(null);

  const [usage, setUsage] = useState<PolicyUsageResponse | null>(null);
  const [usageFailed, setUsageFailed] = useState(false);

  // Modal State
  const [showModal, setShowModal] = useState(false);
  const [isEditing, setIsEditing] = useState(false);
  const [formPolicyKey, setFormPolicyKey] = useState('');
  const [formName, setFormName] = useState('');
  const [formDataType, setFormDataType] = useState('STRING');
  const [formDefaultVal, setFormDefaultVal] = useState('');
  const [formCurrentVal, setFormCurrentVal] = useState('');

  const loadData = async () => {
    setLoading(true);
    try {
      const draft = await fetchDraft(projectKey, envType);
      if (draft && typeof draft.contentJson === 'string') {
        const parsed: ConfigurationSnapshot = JSON.parse(draft.contentJson);
        setSnapshot(parsed);
        setPolicies(Array.isArray(parsed.systemPolicies) ? parsed.systemPolicies : []);
      } else {
        setSnapshot(null);
        setPolicies([]);
      }
    } catch (err) {
      setPolicies([]);
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadData();
  }, [projectKey, envType]);

  useEffect(() => {
    let cancelled = false;
    setUsage(null);
    setUsageFailed(false);
    fetchPolicyUsage(projectKey, envType)
      .then((u) => !cancelled && setUsage(u))
      .catch(() => !cancelled && setUsageFailed(true));
    return () => {
      cancelled = true;
    };
  }, [projectKey, envType]);

  const saveUpdatedPolicies = async (updatedPolicies: SystemPolicy[], successMessage: string) => {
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
        systemPolicies: updatedPolicies,
      };
      await saveDraft(projectKey, envType, newSnap);
      setSnapshot(newSnap);
      setPolicies(updatedPolicies);
      setActionMsg({ type: 'success', text: successMessage });
    } catch (err: any) {
      setActionMsg({ type: 'error', text: '저장 실패: ' + (err.message || err) });
    }
  };

  // Open Add Modal
  const handleOpenAdd = () => {
    if (!canWrite) return;
    setIsEditing(false);
    setFormPolicyKey('');
    setFormName('');
    setFormDataType('STRING');
    setFormDefaultVal('');
    setFormCurrentVal('');
    setShowModal(true);
  };

  // Open Edit Modal
  const handleOpenEdit = (policy: SystemPolicy) => {
    if (!canWrite) return;
    setIsEditing(true);
    setFormPolicyKey(policy.policyKey);
    setFormName(policy.name);
    setFormDataType(policy.dataType);
    setFormDefaultVal(policy.defaultValue);
    setFormCurrentVal(policy.currentValue || policy.defaultValue);
    setShowModal(true);
  };

  // Submit Form
  const handleSubmitForm = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canWrite) return;

    let updatedList: SystemPolicy[];
    if (isEditing) {
      updatedList = policies.map((p) =>
        p.policyKey === formPolicyKey
          ? {
              ...p,
              name: formName,
              dataType: formDataType,
              defaultValue: formDefaultVal,
              currentValue: formCurrentVal,
            }
          : p
      );
    } else {
      if (policies.some((p) => p.policyKey === formPolicyKey)) {
        setActionMsg({ type: 'error', text: `이미 존재하는 정책 키('${formPolicyKey}')입니다.` });
        return;
      }
      const newPolicy: SystemPolicy = {
        policyKey: formPolicyKey.trim(),
        name: formName.trim(),
        dataType: formDataType,
        defaultValue: formDefaultVal,
        currentValue: formCurrentVal.trim() ? formCurrentVal : formDefaultVal,
      };
      updatedList = [...policies, newPolicy];
    }

    await saveUpdatedPolicies(
      updatedList,
      isEditing ? `'${formName}' 정책이 수정되었습니다.` : `새 정책 '${formName}'이 등록되었습니다.`
    );
    setShowModal(false);
  };

  // Delete Policy
  const handleDelete = async (policy: SystemPolicy) => {
    if (!canWrite) return;
    if (!window.confirm(`정말로 정책 '${policy.name}' (${policy.policyKey})를 삭제하시겠습니까?`)) {
      return;
    }
    const updated = policies.filter((p) => p.policyKey !== policy.policyKey);
    await saveUpdatedPolicies(updated, `정책 '${policy.name}'이 삭제되었습니다.`);
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h2 className="text-xl font-bold text-slate-900 flex items-center gap-2">
            <Sliders size={20} className="text-indigo-600" />
            System Policies 관리
          </h2>
          <p className="text-sm text-slate-500">
            비즈니스 코드 재배포 없이 변경 가능한 타입 안전 운영 정책(String, Number, Boolean, JSON)을 관리합니다.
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
              새 System Policy 등록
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

      <PolicyUsagePanel envType={envType} usage={usage} failed={usageFailed} />

      {loading ? (
        <div className="py-16 text-center text-xs text-slate-400">정책 데이터를 불러오는 중...</div>
      ) : policies.length === 0 ? (
        <div className="bg-white rounded-xl border border-dashed border-slate-300 p-12 text-center space-y-3">
          <FileCode2 size={32} className="mx-auto text-slate-300" />
          <p className="text-sm font-semibold text-slate-600">등록된 System Policy가 없습니다.</p>
          <p className="text-xs text-slate-400">새로운 운영 정책을 등록하여 런타임에 동적으로 제어하세요.</p>
          {canWrite && (
            <button
              onClick={handleOpenAdd}
              className="mt-2 px-4 py-2 bg-indigo-600 hover:bg-indigo-700 text-white rounded-lg text-xs font-bold inline-flex items-center gap-1.5"
            >
              <Plus size={14} />
              첫 System Policy 등록
            </button>
          )}
        </div>
      ) : (
        <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
          <table className="w-full text-left text-xs">
            <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
              <tr>
                <th className="px-6 py-3.5">정책 키 (Policy Key)</th>
                <th className="px-6 py-3.5">이름</th>
                <th className="px-6 py-3.5">데이터 타입</th>
                <th className="px-6 py-3.5">기본값 (Default)</th>
                <th className="px-6 py-3.5">현재 적용값 (Current)</th>
                <th className="px-6 py-3.5">사용 서비스</th>
                {canWrite && <th className="px-6 py-3.5 text-right">작업</th>}
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 text-slate-700">
              {policies.map((p) => (
                <tr key={p.policyKey} className="hover:bg-slate-50 transition-colors">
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
                  <td className="px-6 py-4">
                    {!usage ? (
                      <span className="text-slate-400" title={usageFailed ? '사용 현황을 불러오지 못했습니다' : '불러오는 중'}>
                        {usageFailed ? '조회 실패' : '—'}
                      </span>
                    ) : (() => {
                      const users = clientsUsingPolicy(usage, p.policyKey);
                      return users.length > 0 ? (
                        <div className="flex flex-wrap gap-1">
                          {users.map((n) => (
                            <span key={n} className="font-mono text-[11px] font-semibold bg-indigo-50 text-indigo-700 px-2 py-0.5 rounded">
                              {n}
                            </span>
                          ))}
                        </div>
                      ) : (
                        <span className="text-slate-400">선언한 서비스 없음</span>
                      );
                    })()}
                  </td>
                  {canWrite && (
                    <td className="px-6 py-4 text-right">
                      <div className="flex items-center justify-end gap-2">
                        <button
                          onClick={() => handleOpenEdit(p)}
                          className="p-1.5 text-slate-600 hover:text-indigo-600 hover:bg-slate-100 rounded-lg transition-colors"
                          title="정책 값 수정"
                        >
                          <Edit2 size={14} />
                        </button>
                        <button
                          onClick={() => handleDelete(p)}
                          className="p-1.5 text-slate-400 hover:text-rose-600 hover:bg-rose-50 rounded-lg transition-colors"
                          title="정책 삭제"
                        >
                          <Trash2 size={14} />
                        </button>
                      </div>
                    </td>
                  )}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}

      {/* Add / Edit Modal */}
      {showModal && (
        <div className="fixed inset-0 bg-slate-900/40 backdrop-blur-sm flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-2xl max-w-lg w-full p-6 shadow-2xl border border-slate-100 space-y-4 animate-in fade-in zoom-in-95">
            <div className="flex justify-between items-center pb-3 border-b border-slate-100">
              <h3 className="font-bold text-slate-900 text-base flex items-center gap-2">
                <Sliders size={18} className="text-indigo-600" />
                {isEditing ? 'System Policy 수정' : '새 System Policy 등록'}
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
                  정책 고유 식별자 (Policy Key) *
                </label>
                <input
                  type="text"
                  required
                  disabled={isEditing}
                  value={formPolicyKey}
                  onChange={(e) => setFormPolicyKey(e.target.value)}
                  placeholder="예: MAX_RETRY_COUNT"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 font-mono focus:outline-none focus:ring-2 focus:ring-indigo-500 disabled:opacity-60 disabled:cursor-not-allowed"
                />
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">정책 이름 *</label>
                <input
                  type="text"
                  required
                  value={formName}
                  onChange={(e) => setFormName(e.target.value)}
                  placeholder="예: 외부 PG 최대 재시도 횟수"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">데이터 타입 (Data Type)</label>
                <select
                  value={formDataType}
                  onChange={(e) => setFormDataType(e.target.value)}
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500 font-semibold"
                >
                  <option value="STRING">STRING (문자열)</option>
                  <option value="NUMBER">NUMBER (숫자)</option>
                  <option value="BOOLEAN">BOOLEAN (참/거짓)</option>
                  <option value="JSON">JSON (객체/배열)</option>
                </select>
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">기본값 (Default Value) *</label>
                <input
                  type="text"
                  required
                  value={formDefaultVal}
                  onChange={(e) => setFormDefaultVal(e.target.value)}
                  placeholder="예: 3"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 font-mono focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">
                  현재 적용값 (Current Value)
                </label>
                <input
                  type="text"
                  value={formCurrentVal}
                  onChange={(e) => setFormCurrentVal(e.target.value)}
                  placeholder="비워둘 경우 기본값 적용"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs text-slate-900 font-mono font-bold text-indigo-600 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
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
                  {isEditing ? '변경사항 저장' : '정책 등록'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
};
