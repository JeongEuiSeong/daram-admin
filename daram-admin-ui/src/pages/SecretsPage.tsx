import React, { useEffect, useState } from 'react';
import { EnvironmentType, SecretItem } from '../types';
import { createSecret, fetchSecrets, deleteSecret } from '../api/client';
import {
  KeyRound,
  Plus,
  Lock,
  ShieldCheck,
  ShieldAlert,
  Edit2,
  Trash2,
  RefreshCw,
  Check,
  AlertTriangle,
  X,
} from 'lucide-react';

interface SecretsProps {
  projectKey: string;
  envType: EnvironmentType;
  canWrite: boolean;
  operator: string;
}

export const SecretsPage: React.FC<SecretsProps> = ({
  projectKey,
  envType,
  canWrite,
  operator,
}) => {
  const [secrets, setSecrets] = useState<SecretItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [actionMsg, setActionMsg] = useState<{ type: 'success' | 'error'; text: string } | null>(null);

  // Modal State
  const [showModal, setShowModal] = useState(false);
  const [isRotating, setIsRotating] = useState(false);
  const [formSecretKey, setFormSecretKey] = useState('');
  const [formPlainValue, setFormPlainValue] = useState('');

  const loadSecrets = () => {
    setLoading(true);
    fetchSecrets(projectKey, envType)
      .then(setSecrets)
      .catch(() => setSecrets([]))
      .finally(() => setLoading(false));
  };

  useEffect(() => {
    loadSecrets();
  }, [projectKey, envType]);

  const handleOpenAdd = () => {
    if (!canWrite) return;
    setIsRotating(false);
    setFormSecretKey('');
    setFormPlainValue('');
    setShowModal(true);
  };

  const handleOpenRotate = (sec: SecretItem) => {
    if (!canWrite) return;
    setIsRotating(true);
    setFormSecretKey(sec.secretKey);
    setFormPlainValue('');
    setShowModal(true);
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canWrite || !formSecretKey || !formPlainValue) return;

    setActionMsg(null);
    try {
      await createSecret(projectKey, envType, formSecretKey, formPlainValue, operator);
      setShowModal(false);
      setFormSecretKey('');
      setFormPlainValue('');
      setActionMsg({
        type: 'success',
        text: isRotating
          ? `시크릿 '${formSecretKey}'의 키 회전(재암호화)이 완료되었습니다.`
          : `신규 시크릿 '${formSecretKey}'이 안전하게 봉투 암호화(Envelope Encryption)되어 등록되었습니다.`,
      });
      loadSecrets();
    } catch (err: any) {
      setActionMsg({ type: 'error', text: '시크릿 저장 실패: ' + (err.message || err) });
    }
  };

  const handleDelete = async (sec: SecretItem) => {
    if (!canWrite) return;
    if (!window.confirm(`정말로 시크릿 '${sec.secretKey}' (Ref: ${sec.refId})를 영구 삭제하시겠습니까?`)) {
      return;
    }

    setActionMsg(null);
    try {
      await deleteSecret(projectKey, envType, sec.refId, operator);
      setActionMsg({ type: 'success', text: `시크릿 '${sec.secretKey}'이 성공적으로 삭제되었습니다.` });
      loadSecrets();
    } catch (err: any) {
      setActionMsg({ type: 'error', text: '시크릿 삭제 실패: ' + (err.message || err) });
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h2 className="text-xl font-bold text-slate-900 flex items-center gap-2">
            <KeyRound size={20} className="text-indigo-600" />
            시크릿 참조 (Secret References) 관리
          </h2>
          <p className="text-sm text-slate-500">
            시크릿 원문은 설정 스냅샷에 포함되지 않고 DB 봉투 암호화(Envelope Encryption) 및 KMS/Vault로 격리 보관됩니다.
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
              새 시크릿 등록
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
        <div className="py-16 text-center text-xs text-slate-400">시크릿 데이터를 불러오는 중...</div>
      ) : secrets.length === 0 ? (
        <div className="bg-white rounded-xl border border-dashed border-slate-300 p-12 text-center space-y-3">
          <KeyRound size={32} className="mx-auto text-slate-300" />
          <p className="text-sm font-semibold text-slate-600">등록된 시크릿이 없습니다.</p>
          <p className="text-xs text-slate-400">외부 연동 API 키나 인증 토큰을 등록하여 안전하게 암호화하세요.</p>
          {canWrite && (
            <button
              onClick={handleOpenAdd}
              className="mt-2 px-4 py-2 bg-indigo-600 hover:bg-indigo-700 text-white rounded-lg text-xs font-bold inline-flex items-center gap-1.5"
            >
              <Plus size={14} />
              첫 시크릿 등록
            </button>
          )}
        </div>
      ) : (
        <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
          <table className="w-full text-left text-xs">
            <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
              <tr>
                <th className="px-6 py-3.5">참조 식별자 (Ref ID)</th>
                <th className="px-6 py-3.5">시크릿 키 (Key)</th>
                <th className="px-6 py-3.5">저장소 Provider</th>
                <th className="px-6 py-3.5">마스킹된 값 (Masked)</th>
                <th className="px-6 py-3.5">보안 등급</th>
                {canWrite && <th className="px-6 py-3.5 text-right">작업</th>}
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 text-slate-700">
              {secrets.map((sec) => (
                <tr key={sec.refId} className="hover:bg-slate-50 transition-colors">
                  <td className="px-6 py-4 font-mono font-bold text-indigo-600">{sec.refId}</td>
                  <td className="px-6 py-4 font-mono font-medium text-slate-900">{sec.secretKey}</td>
                  <td className="px-6 py-4 font-mono text-slate-500">{sec.providerType}</td>
                  <td className="px-6 py-4 font-mono text-slate-400">••••••••••••</td>
                  <td className="px-6 py-4">
                    <span className="inline-flex items-center gap-1 text-[11px] font-semibold text-emerald-700 bg-emerald-50 px-2 py-0.5 rounded-full">
                      <ShieldCheck size={12} />
                      AES-GCM-256 Encrypted
                    </span>
                  </td>
                  {canWrite && (
                    <td className="px-6 py-4 text-right">
                      <div className="flex items-center justify-end gap-2">
                        <button
                          onClick={() => handleOpenRotate(sec)}
                          className="px-2.5 py-1.5 bg-slate-100 hover:bg-slate-200 text-slate-700 rounded-lg text-xs font-semibold flex items-center gap-1 transition-colors"
                          title="시크릿 값 회전 (Rotate)"
                        >
                          <RefreshCw size={12} />
                          키 회전(수정)
                        </button>
                        <button
                          onClick={() => handleDelete(sec)}
                          className="p-1.5 text-slate-400 hover:text-rose-600 hover:bg-rose-50 rounded-lg transition-colors"
                          title="시크릿 삭제"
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

      {/* Modal: Create or Rotate Secret */}
      {showModal && (
        <div className="fixed inset-0 bg-slate-900/40 backdrop-blur-sm flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-2xl max-w-md w-full p-6 shadow-2xl border border-slate-100 space-y-4 animate-in fade-in zoom-in-95">
            <div className="flex justify-between items-center pb-2 border-b border-slate-100">
              <h3 className="font-bold text-slate-900 text-base flex items-center gap-2">
                <Lock size={16} className="text-indigo-600" />
                {isRotating ? '시크릿 값 회전 (재암호화)' : '새 시크릿 등록'}
              </h3>
              <button onClick={() => setShowModal(false)} className="text-slate-400 hover:text-slate-600 text-sm">
                ✕
              </button>
            </div>

            <form onSubmit={handleSubmit} className="space-y-4">
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">시크릿 키 (Key) *</label>
                <input
                  type="text"
                  required
                  disabled={isRotating}
                  value={formSecretKey}
                  onChange={(e) => setFormSecretKey(e.target.value)}
                  placeholder="예: PAYMENT_API_KEY"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs font-mono font-bold text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500 disabled:opacity-60 disabled:cursor-not-allowed"
                />
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">
                  {isRotating ? '새로운 비밀값 (New Plain Value) *' : '비밀값 원문 (Plain Value) *'}
                </label>
                <input
                  type="password"
                  required
                  value={formPlainValue}
                  onChange={(e) => setFormPlainValue(e.target.value)}
                  placeholder="민감 키 원문 입력 (저장 시 AES-256 암호화)"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs font-mono text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              <div className="p-3 bg-indigo-50/60 rounded-xl border border-indigo-100 text-[11px] text-indigo-900 space-y-1">
                <p className="font-bold flex items-center gap-1 text-indigo-700">
                  <ShieldCheck size={13} />
                  봉투 암호화 (Envelope Encryption) 보장
                </p>
                <p>
                  입력된 비밀값은 즉시 1회용 데이터 키(DEK)로 암호화되며, DEK는 시스템 마스터 키(KEK)로 이중 암호화되어 안전하게 보관됩니다.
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
                  {isRotating ? '키 회전 완료' : '암호화 저장'}
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
};
