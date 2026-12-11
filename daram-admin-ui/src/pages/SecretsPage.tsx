import React, { useEffect, useState } from 'react';
import { EnvironmentType, SecretItem } from '../types';
import { createSecret, fetchSecrets, deleteSecret } from '../api/client';
import { Button } from '../components/Button';
import { navLabel } from '../navigation';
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
}

export const SecretsPage: React.FC<SecretsProps> = ({
  projectKey,
  envType,
  canWrite,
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
      await createSecret(projectKey, envType, formSecretKey, formPlainValue);
      setShowModal(false);
      setFormSecretKey('');
      setFormPlainValue('');
      setActionMsg({
        type: 'success',
        text: isRotating
          ? `보안 키 '${formSecretKey}'의 값이 교체되었습니다.`
          : `새 보안 키 '${formSecretKey}'이 암호화되어 등록되었습니다.`,
      });
      loadSecrets();
    } catch (err: any) {
      setActionMsg({ type: 'error', text: '보안 키 저장 실패: ' + (err.message || err) });
    }
  };

  const handleDelete = async (sec: SecretItem) => {
    if (!canWrite) return;
    if (!window.confirm(`정말로 보안 키 '${sec.secretKey}' (참조 ID: ${sec.refId})를 영구 삭제하시겠습니까?`)) {
      return;
    }

    setActionMsg(null);
    try {
      await deleteSecret(projectKey, envType, sec.refId);
      setActionMsg({ type: 'success', text: `보안 키 '${sec.secretKey}'이 삭제되었습니다.` });
      loadSecrets();
    } catch (err: any) {
      setActionMsg({ type: 'error', text: '보안 키 삭제 실패: ' + (err.message || err) });
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h2 className="text-xl font-bold text-slate-900 flex items-center gap-2">
            <KeyRound size={20} className="text-indigo-600" />
            {navLabel('secrets')}
          </h2>
          <p className="text-sm text-slate-500">
            비밀번호·API 키 같은 값은 암호화해 따로 보관하며, 저장 후에는 원문을 다시 볼 수 없습니다.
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
              새 보안 키 등록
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

      {loading ? (
        <div className="py-16 text-center text-xs text-slate-500">보안 키 데이터를 불러오는 중...</div>
      ) : secrets.length === 0 ? (
        <div className="bg-white rounded-xl border border-dashed border-slate-300 p-12 text-center space-y-3">
          <KeyRound size={32} className="mx-auto text-slate-300" />
          <p className="text-sm font-semibold text-slate-600">등록된 보안 키가 없습니다.</p>
          <p className="text-xs text-slate-500">외부 연동에 쓰는 API 키나 인증 토큰을 등록하면 암호화되어 보관됩니다.</p>
          {canWrite && (
            <Button variant="primary" onClick={handleOpenAdd} icon={<Plus size={14} />} className="mt-2">
              첫 보안 키 등록
            </Button>
          )}
        </div>
      ) : (
        <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
          <table className="w-full text-left text-xs">
            <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
              <tr>
                <th className="px-6 py-3.5">참조 ID</th>
                <th className="px-6 py-3.5">보안 키 이름</th>
                <th className="px-6 py-3.5">보관 방식</th>
                <th className="px-6 py-3.5">저장된 값</th>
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
                  <td className="px-6 py-4 font-mono text-slate-500">••••••••••••</td>
                  <td className="px-6 py-4">
                    <span className="inline-flex items-center gap-1 text-[11px] font-semibold text-emerald-700 bg-emerald-50 px-2 py-0.5 rounded-full">
                      <ShieldCheck size={12} />
                      암호화되어 저장됨
                    </span>
                  </td>
                  {canWrite && (
                    <td className="px-6 py-4 text-right">
                      <div className="flex items-center justify-end gap-2">
                        <Button size="sm" onClick={() => handleOpenRotate(sec)} icon={<RefreshCw size={12} />}>
                          값 교체
                        </Button>
                        <Button size="sm" variant="danger" onClick={() => handleDelete(sec)} icon={<Trash2 size={13} />}>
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

      {/* Modal: Create or Rotate Secret */}
      {showModal && (
        <div className="fixed inset-0 bg-slate-900/40 backdrop-blur-sm flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-2xl max-w-md w-full p-6 shadow-2xl border border-slate-100 space-y-4 animate-in fade-in zoom-in-95">
            <div className="flex justify-between items-center pb-2 border-b border-slate-100">
              <h3 className="font-bold text-slate-900 text-base flex items-center gap-2">
                <Lock size={16} className="text-indigo-600" />
                {isRotating ? '보안 키 값 교체' : '새 보안 키 등록'}
              </h3>
              <button
                onClick={() => setShowModal(false)}
                title="닫기"
                aria-label="닫기"
                className="text-slate-500 hover:text-slate-700 text-sm"
              >
                ✕
              </button>
            </div>

            <form onSubmit={handleSubmit} className="space-y-4">
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">보안 키 이름 *</label>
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
                  {isRotating ? '새 값 *' : '값 *'}
                </label>
                <input
                  type="password"
                  required
                  value={formPlainValue}
                  onChange={(e) => setFormPlainValue(e.target.value)}
                  placeholder="저장하면 암호화됩니다"
                  className="w-full px-3 py-2 bg-slate-50 border border-slate-200 rounded-xl text-xs font-mono text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
              </div>

              <div className="p-3 bg-indigo-50/60 rounded-xl border border-indigo-100 text-[11px] text-indigo-900 space-y-1">
                <p className="font-bold flex items-center gap-1 text-indigo-700">
                  <ShieldCheck size={13} />
                  암호화되어 보관됩니다
                </p>
                <p>
                  입력한 값은 저장하는 즉시 이중으로 암호화되며, 저장 후에는 원문을 다시 볼 수 없습니다.
                </p>
              </div>

              <div className="pt-3 flex justify-end gap-2 border-t border-slate-100">
                <Button onClick={() => setShowModal(false)}>취소</Button>
                <Button type="submit" variant="primary">
                  {isRotating ? '값 교체 완료' : '암호화하여 저장'}
                </Button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
};
