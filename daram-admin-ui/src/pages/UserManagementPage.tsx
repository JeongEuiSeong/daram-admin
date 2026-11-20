import React, { useEffect, useState } from 'react';
import { UserSummary, UserGroup } from '../types';
import { fetchUsers, fetchGroups, unlockUser, createUser, updateUserGroup } from '../api/client';
import { Users, UserPlus, Lock, Unlock, ShieldAlert, CheckCircle2, Shield, AlertTriangle } from 'lucide-react';

interface UserManagementProps {
  currentUsername: string;
}

export const UserManagementPage: React.FC<UserManagementProps> = ({ currentUsername }) => {
  const [users, setUsers] = useState<UserSummary[]>([]);
  const [groups, setGroups] = useState<UserGroup[]>([]);
  const [loading, setLoading] = useState(true);
  const [showAddModal, setShowAddModal] = useState(false);
  const [actionMsg, setActionMsg] = useState<{ type: 'success' | 'error'; text: string } | null>(null);

  // New user form state
  const [newUsername, setNewUsername] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [newEmail, setNewEmail] = useState('');
  const [newRole, setNewRole] = useState('OPERATOR');
  const [newGroupId, setNewGroupId] = useState<number>(2);

  const loadData = async () => {
    setLoading(true);
    try {
      const [u, g] = await Promise.all([fetchUsers(), fetchGroups()]);
      setUsers(u);
      setGroups(g);
    } catch (e: any) {
      setActionMsg({ type: 'error', text: '데이터 조회 실패: ' + e.message });
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadData();
  }, []);

  const handleUnlock = async (userId: number, targetUsername: string) => {
    if (!window.confirm(`정말로 사용자 '${targetUsername}'의 계정 잠금을 해제하시겠습니까?`)) return;
    setActionMsg(null);
    try {
      await unlockUser(userId);
      setActionMsg({ type: 'success', text: `'${targetUsername}' 계정 잠금이 성공적으로 해제되었습니다.` });
      loadData();
    } catch (e: any) {
      setActionMsg({ type: 'error', text: e.message });
    }
  };

  const handleGroupChange = async (userId: number, targetUsername: string, groupId: number) => {
    setActionMsg(null);
    try {
      await updateUserGroup(userId, groupId);
      setActionMsg({ type: 'success', text: `'${targetUsername}'의 권한 그룹이 변경되었습니다. (기존 세션 즉각 만료됨)` });
      loadData();
    } catch (e: any) {
      setActionMsg({ type: 'error', text: e.message });
    }
  };

  const handleCreateUser = async (e: React.FormEvent) => {
    e.preventDefault();
    setActionMsg(null);
    try {
      await createUser({
        username: newUsername,
        password: newPassword,
        email: newEmail,
        role: newRole,
        groupId: Number(newGroupId),
      });
      setShowAddModal(false);
      setNewUsername('');
      setNewPassword('');
      setNewEmail('');
      setActionMsg({ type: 'success', text: `신규 사용자 '${newUsername}'이 등록되었습니다.` });
      loadData();
    } catch (e: any) {
      setActionMsg({ type: 'error', text: e.message });
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex justify-between items-center">
        <div>
          <h2 className="text-xl font-bold text-slate-900 flex items-center gap-2">
            <Users size={20} className="text-indigo-600" />
            사용자 및 권한 그룹 관리 (User & RBAC)
          </h2>
          <p className="text-sm text-slate-500">
            금융권 보안 규정 준수: 5회 오류 잠금 해제, 그룹별 화면/API 접근 권한 매핑, 신규 사용자 생성
          </p>
        </div>
        <button
          onClick={() => setShowAddModal(true)}
          className="px-4 py-2 bg-indigo-600 hover:bg-indigo-700 text-white rounded-lg text-xs font-bold flex items-center gap-1.5 shadow-sm"
        >
          <UserPlus size={15} />
          신규 사용자 등록
        </button>
      </div>

      {actionMsg && (
        <div
          className={`p-3.5 rounded-xl border flex items-center gap-2 text-xs font-medium ${
            actionMsg.type === 'success'
              ? 'bg-emerald-50 border-emerald-200 text-emerald-800'
              : 'bg-rose-50 border-rose-200 text-rose-800'
          }`}
        >
          {actionMsg.type === 'success' ? <CheckCircle2 size={16} /> : <AlertTriangle size={16} />}
          <span>{actionMsg.text}</span>
        </div>
      )}

      {/* Users Table */}
      <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
        <div className="px-6 py-4 border-b border-slate-200 bg-slate-50/50 flex justify-between items-center">
          <h3 className="font-bold text-xs text-slate-800 uppercase tracking-wider">
            운영자 계정 목록 ({users.length}명)
          </h3>
          <span className="text-xs text-slate-400">※ 최고 관리자(SUPER_ADMIN)만 잠금 해제 및 그룹 변경이 가능합니다.</span>
        </div>

        <table className="w-full text-left text-xs">
          <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
            <tr>
              <th className="px-6 py-3.5">사용자 ID</th>
              <th className="px-6 py-3.5">이메일</th>
              <th className="px-6 py-3.5">시스템 역할</th>
              <th className="px-6 py-3.5">소속 그룹 (RBAC)</th>
              <th className="px-6 py-3.5">계정 상태</th>
              <th className="px-6 py-3.5">연속 실패</th>
              <th className="px-6 py-3.5">최근 접속일</th>
              <th className="px-6 py-3.5 text-right">관리 액션</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 text-slate-700">
            {users.map((u) => (
              <tr key={u.id} className="hover:bg-slate-50 transition-colors">
                <td className="px-6 py-4 font-mono font-bold text-slate-900">
                  {u.username}
                  {u.username === currentUsername && (
                    <span className="ml-2 text-[10px] bg-indigo-50 text-indigo-700 px-1.5 py-0.5 rounded font-sans font-bold">
                      본인
                    </span>
                  )}
                </td>
                <td className="px-6 py-4 text-slate-600 font-mono text-[11px]">{u.email}</td>
                <td className="px-6 py-4 font-semibold text-slate-800">{u.role}</td>
                <td className="px-6 py-4">
                  <select
                    value={u.groupId || 2}
                    onChange={(e) => handleGroupChange(u.id, u.username, Number(e.target.value))}
                    disabled={u.role === 'SUPER_ADMIN'}
                    className="border border-slate-200 rounded px-2 py-1 text-xs bg-slate-50 font-medium disabled:opacity-50"
                  >
                    {groups.map((g) => (
                      <option key={g.id} value={g.id}>
                        {g.groupName}
                      </option>
                    ))}
                  </select>
                </td>
                <td className="px-6 py-4">
                  <span
                    className={`inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[11px] font-bold ${
                      u.status === 'ACTIVE'
                        ? 'bg-emerald-50 text-emerald-700 border border-emerald-200'
                        : u.status === 'LOCKED'
                        ? 'bg-rose-50 text-rose-700 border border-rose-200 font-black'
                        : 'bg-amber-50 text-amber-700 border border-amber-200'
                    }`}
                  >
                    {u.status === 'LOCKED' && <Lock size={12} />}
                    {u.status}
                  </span>
                </td>
                <td className="px-6 py-4 font-mono font-bold">
                  <span className={u.failedLoginAttempts >= 5 ? 'text-rose-600' : 'text-slate-600'}>
                    {u.failedLoginAttempts} / 5회
                  </span>
                </td>
                <td className="px-6 py-4 font-mono text-[11px] text-slate-500">
                  {u.lastLoginAt ? new Date(u.lastLoginAt).toLocaleString('ko-KR') : '접속 기록 없음'}
                </td>
                <td className="px-6 py-4 text-right">
                  {u.status === 'LOCKED' ? (
                    <button
                      onClick={() => handleUnlock(u.id, u.username)}
                      className="px-3 py-1.5 bg-rose-600 hover:bg-rose-700 text-white rounded-lg font-bold text-xs flex items-center gap-1 ml-auto shadow-sm animate-pulse"
                    >
                      <Unlock size={13} />
                      잠금 해제 (Unlock)
                    </button>
                  ) : (
                    <span className="text-slate-400 text-[11px]">정상</span>
                  )}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {/* Add User Modal */}
      {showAddModal && (
        <div className="fixed inset-0 bg-slate-900/60 backdrop-blur-sm z-50 flex items-center justify-center p-4">
          <div className="bg-white rounded-2xl max-w-md w-full p-6 shadow-2xl border border-slate-200">
            <h3 className="text-base font-bold text-slate-900 mb-1 flex items-center gap-2">
              <UserPlus size={18} className="text-indigo-600" />
              신규 운영자 계정 등록
            </h3>
            <p className="text-xs text-slate-500 mb-4">
              금융권 비밀번호 복잡도(8자 이상, 대소문자/숫자/특수문자 조합)가 적용됩니다.
            </p>

            <form onSubmit={handleCreateUser} className="space-y-4">
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">아이디 (ID)</label>
                <input
                  type="text"
                  value={newUsername}
                  onChange={(e) => setNewUsername(e.target.value)}
                  placeholder="예: operator2"
                  className="w-full px-3 py-2 border border-slate-200 rounded-lg text-xs font-mono"
                  required
                />
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">
                  초기 비밀번호 (금융권 복잡도 규칙)
                </label>
                <input
                  type="password"
                  value={newPassword}
                  onChange={(e) => setNewPassword(e.target.value)}
                  placeholder="예: SecPass2026!#"
                  className="w-full px-3 py-2 border border-slate-200 rounded-lg text-xs font-mono"
                  required
                />
                <p className="text-[10px] text-slate-400 mt-1">
                  • 8자 이상, 영문 대문자/소문자/숫자/특수문자 중 3종류 이상 조합 필수 (아이디 포함 불가)
                </p>
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">이메일</label>
                <input
                  type="email"
                  value={newEmail}
                  onChange={(e) => setNewEmail(e.target.value)}
                  placeholder="operator2@daram.io"
                  className="w-full px-3 py-2 border border-slate-200 rounded-lg text-xs font-mono"
                  required
                />
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block text-xs font-bold text-slate-700 mb-1">역할 (Role)</label>
                  <select
                    value={newRole}
                    onChange={(e) => setNewRole(e.target.value)}
                    className="w-full px-3 py-2 border border-slate-200 rounded-lg text-xs bg-slate-50 font-bold"
                  >
                    <option value="OPERATOR">OPERATOR (운영자)</option>
                    <option value="VIEWER">VIEWER (조회전용)</option>
                    <option value="SUPER_ADMIN">SUPER_ADMIN (최고관리자)</option>
                  </select>
                </div>
                <div>
                  <label className="block text-xs font-bold text-slate-700 mb-1">소속 그룹 (RBAC)</label>
                  <select
                    value={newGroupId}
                    onChange={(e) => setNewGroupId(Number(e.target.value))}
                    className="w-full px-3 py-2 border border-slate-200 rounded-lg text-xs bg-slate-50 font-bold"
                  >
                    {groups.map((g) => (
                      <option key={g.id} value={g.id}>
                        {g.groupName}
                      </option>
                    ))}
                  </select>
                </div>
              </div>

              <div className="flex gap-2 pt-3">
                <button
                  type="button"
                  onClick={() => setShowAddModal(false)}
                  className="w-1/3 py-2.5 bg-slate-100 hover:bg-slate-200 text-slate-700 rounded-xl text-xs font-bold"
                >
                  취소
                </button>
                <button
                  type="submit"
                  className="w-2/3 py-2.5 bg-indigo-600 hover:bg-indigo-700 text-white rounded-xl text-xs font-bold shadow-md shadow-indigo-600/30"
                >
                  사용자 등록 완료
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
};
