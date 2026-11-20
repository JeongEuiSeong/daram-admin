import React, { useEffect, useState } from 'react';
import { EnvironmentType, SecretItem } from '../types';
import { createSecret, fetchSecrets } from '../api/client';
import { KeyRound, Plus, Lock, ShieldCheck } from 'lucide-react';

interface SecretsProps {
  projectKey: string;
  envType: EnvironmentType;
}

export const SecretsPage: React.FC<SecretsProps> = ({ projectKey, envType }) => {
  const [secrets, setSecrets] = useState<SecretItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [showAddModal, setShowAddModal] = useState(false);
  const [newKey, setNewKey] = useState('');
  const [newValue, setNewValue] = useState('');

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

  const handleCreate = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newKey || !newValue) return;
    await createSecret(projectKey, envType, newKey, newValue);
    setShowAddModal(false);
    setNewKey('');
    setNewValue('');
    loadSecrets();
  };

  return (
    <div className="space-y-6">
      <div className="flex justify-between items-center">
        <div>
          <h2 className="text-xl font-bold text-slate-900">시크릿 참조 (Secret References) 관리</h2>
          <p className="text-sm text-slate-500">
            시크릿 원문은 설정 스냅샷에 포함되지 않고 DB 봉투 암호화(Envelope Encryption) 및 Vault로 격리 보관됩니다.
          </p>
        </div>
        <button
          onClick={() => setShowAddModal(true)}
          className="px-4 py-2 bg-indigo-600 hover:bg-indigo-700 text-white rounded-lg text-xs font-bold flex items-center gap-1.5 shadow-sm"
        >
          <Plus size={15} />
          새 시크릿 등록
        </button>
      </div>

      <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
        <table className="w-full text-left text-xs">
          <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
            <tr>
              <th className="px-6 py-3.5">참조 식별자 (Ref ID)</th>
              <th className="px-6 py-3.5">시크릿 키 (Key)</th>
              <th className="px-6 py-3.5">저장소 Provider</th>
              <th className="px-6 py-3.5">마스킹된 값 (Masked)</th>
              <th className="px-6 py-3.5">보안 등급</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 text-slate-700">
            {secrets.map((sec) => (
              <tr key={sec.refId} className="hover:bg-slate-50">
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
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {showAddModal && (
        <div className="fixed inset-0 bg-slate-900/40 backdrop-blur-sm flex items-center justify-center z-50 p-4">
          <div className="bg-white rounded-2xl max-w-md w-full p-6 shadow-2xl border border-slate-100 space-y-4">
            <div className="flex justify-between items-center pb-2 border-b border-slate-100">
              <h3 className="font-bold text-slate-900 text-base flex items-center gap-2">
                <Lock size={16} className="text-indigo-600" />
                새 시크릿 등록
              </h3>
              <button onClick={() => setShowAddModal(false)} className="text-slate-400 hover:text-slate-600 text-sm">
                ✕
              </button>
            </div>

            <form onSubmit={handleCreate} className="space-y-4 text-xs">
              <div>
                <label className="font-bold text-slate-700 block mb-1">시크릿 키 (Key Name):</label>
                <input
                  type="text"
                  placeholder="예: PAYMENT_API_KEY, OAUTH_CLIENT_SECRET"
                  value={newKey}
                  onChange={(e) => setNewKey(e.target.value)}
                  className="w-full border border-slate-300 rounded-lg p-2.5 font-mono focus:outline-none focus:ring-2 focus:ring-indigo-500"
                  required
                />
              </div>

              <div>
                <label className="font-bold text-slate-700 block mb-1">시크릿 원문 (Plain Secret Value):</label>
                <input
                  type="password"
                  placeholder="암호화되어 저장될 원문 값"
                  value={newValue}
                  onChange={(e) => setNewValue(e.target.value)}
                  className="w-full border border-slate-300 rounded-lg p-2.5 font-mono focus:outline-none focus:ring-2 focus:ring-indigo-500"
                  required
                />
              </div>

              <div className="flex justify-end gap-2 pt-2">
                <button
                  type="button"
                  onClick={() => setShowAddModal(false)}
                  className="px-4 py-2 border border-slate-300 rounded-lg text-slate-700 font-semibold hover:bg-slate-50"
                >
                  취소
                </button>
                <button
                  type="submit"
                  className="px-4 py-2 bg-indigo-600 hover:bg-indigo-700 text-white rounded-lg font-bold shadow-sm"
                >
                  암호화 저장
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
};
