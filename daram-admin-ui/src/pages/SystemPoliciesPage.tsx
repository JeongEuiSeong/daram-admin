import React, { useEffect, useState } from 'react';
import { EnvironmentType, SystemPolicy, ConfigurationSnapshot, PolicyUsageResponse } from '../types';
import { fetchDraft, saveDraft, fetchPolicyUsage } from '../api/client';
import { Button } from '../components/Button';
import { navLabel } from '../navigation';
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
      setActionMsg({ type: 'success', text: successMessage + ' (배포 후 반영)' });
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
        setActionMsg({ type: 'error', text: `이미 존재하는 설정 키('${formPolicyKey}')입니다.` });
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
      isEditing ? `'${formName}' 설정값이 수정되었습니다.` : `새 설정값 '${formName}'이 등록되었습니다.`
    );
    setShowModal(false);
  };

  // Delete Policy
  const handleDelete = async (policy: SystemPolicy) => {
    if (!canWrite) return;
    if (!window.confirm(`정말로 설정값 '${policy.name}' (${policy.policyKey})를 삭제하시겠습니까?`)) {
      return;
    }
    const updated = policies.filter((p) => p.policyKey !== policy.policyKey);
    await saveUpdatedPolicies(updated, `설정값 '${policy.name}'이 삭제되었습니다.`);
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h2 className="text-xl font-bold text-slate-900 flex items-center gap-2">
            <Sliders size={20} className="text-indigo-600" />
            {navLabel('system-policies')}
          </h2>
          <p className="text-sm text-slate-500">
            서비스를 다시 배포하지 않고도 바꿀 수 있는 운영 값을 관리합니다. 변경 내용은 '설정 변경·배포'에서 배포해야 서비스에 반영됩니다.
          </p>
        </div>

        <div className="flex items-center gap-2">
          {!canWrite ? (
            <span className="px-3 py-1.5 rounded-lg bg-amber-50 border border-amber-200 text-amber-800 text-xs font-semibold flex items-center gap-1.5 shadow-sm">
              <ShieldAlert size={14} className="text-amber-600" />
              읽기 전용 모드 (수정 권한 없음)
            </span>
          ) : (
            <Button variant="primary" onClick={handleOpenAdd} icon={<Plus size={15} />}>
              새 설정값 등록
            </Button>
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
          <button
            onClick={() => setActionMsg(null)}
            title="닫기"
            aria-label="닫기"
            className="text-slate-500 hover:text-slate-700"
          >
            <X size={14} />
          </button>
        </div>
      )}

      <PolicyUsagePanel envType={envType} usage={usage} failed={usageFailed} />

      {loading ? (
        <div className="py-16 text-center text-xs text-slate-500">설정값 데이터를 불러오는 중...</div>
      ) : policies.length === 0 ? (
        <div className="bg-white rounded-xl border border-dashed border-slate-300 p-12 text-center space-y-3">
          <FileCode2 size={32} className="mx-auto text-slate-300" />
          <p className="text-sm font-semibold text-slate-600">등록된 운영 설정값이 없습니다.</p>
          <p className="text-xs text-slate-500">운영 설정값을 등록한 뒤 '설정 변경·배포'에서 배포하면 서비스에 반영됩니다.</p>
          {canWrite && (
            <Button variant="primary" onClick={handleOpenAdd} icon={<Plus size={14} />} className="mt-2">
              첫 설정값 등록
            </Button>
          )}
        </div>
      ) : (
        <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
          <table className="w-full text-left text-xs">
            <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
              <tr>
                <th className="px-6 py-3.5">설정 키</th>
                <th className="px-6 py-3.5">이름</th>
                <th className="px-6 py-3.5">값 형식</th>
                <th className="px-6 py-3.5">기본값</th>
                <th className="px-6 py-3.5">현재 값</th>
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
                  <td className="px-6 py-4 font-mono text-slate-500">{p.defaultValue}</td>
                  <td className="px-6 py-4 font-mono font-bold text-indigo-600">
                    {p.currentValue || p.defaultValue}
                  </td>
                  <td className="px-6 py-4">
                    {!usage ? (
                      <span className="text-slate-500" title={usageFailed ? '사용 현황을 불러오지 못했습니다' : '불러오는 중'}>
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
                        <span className="text-slate-500">선언한 서비스 없음</span>
                      );
                    })()}
                  </td>
                  {canWrite && (
                    <td className="px-6 py-4 text-right">
                      <div className="flex items-center justify-end gap-2">
                        <Button size="sm" onClick={() => handleOpenEdit(p)} icon={<Edit2 size={13} />}>
                          수정
                        </Button>
                        <Button size="sm" variant="danger" onClick={() => handleDelete(p)} icon={<Trash2 size={13} />}>
                          삭제
                        </Button>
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
                {isEditing ? '설정값 수정' : '새 설정값 등록'}
              </h3>
              <button
                onClick={() => setShowModal(false)}
                title="닫기"
                aria-label="닫기"
                className="text-slate-500 hover:text-slate-700 text-sm p-1 rounded-lg hover:bg-slate-100"
              >
                ✕
              </button>
            </div>

            <form onSubmit={handleSubmitForm} className="space-y-4">
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">
                  설정 키 *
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
                <label className="block text-xs font-bold text-slate-700 mb-1">이름 *</label>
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
                <label className="block text-xs font-bold text-slate-700 mb-1">값 형식</label>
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
                <label className="block text-xs font-bold text-slate-700 mb-1">기본값 *</label>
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
                  현재 값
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
                <Button onClick={() => setShowModal(false)}>취소</Button>
                <Button type="submit" variant="primary">
                  {isEditing ? '변경사항 저장' : '등록'}
                </Button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
};
