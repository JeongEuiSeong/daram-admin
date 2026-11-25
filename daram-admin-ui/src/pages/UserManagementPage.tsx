import React, { useEffect, useState } from 'react';
import { UserSummary, UserGroup } from '../types';
import {
  fetchUsers,
  fetchGroups,
  unlockUser,
  createUser,
  updateUserGroup,
  deleteUser,
  resetUserPassword,
} from '../api/client';
import {
  Users,
  UserPlus,
  Lock,
  Unlock,
  ShieldAlert,
  CheckCircle2,
  Shield,
  AlertTriangle,
  KeyRound,
  Trash2,
  RefreshCw,
  X,
  Check,
} from 'lucide-react';

interface UserManagementProps {
  currentUsername: string;
  canWrite?: boolean;
}

export const UserManagementPage: React.FC<UserManagementProps> = ({ currentUsername, canWrite = true }) => {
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

  // Reset password modal state
  const [showResetModal, setShowResetModal] = useState(false);
  const [resetTargetUser, setResetTargetUser] = useState<UserSummary | null>(null);
  const [resetNewPassword, setResetNewPassword] = useState('');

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

  const handleUnlock = async (userId: number, targetUsername: string, isDormant: boolean) => {
    if (!canWrite) return;
    const actionLabel = isDormant ? '휴면 복구' : '계정 잠금 해제';
    if (!window.confirm(`정말로 사용자 '${targetUsername}'의 ${actionLabel}를 진행하시겠습니까?`)) return;
    setActionMsg(null);
    try {
      await unlockUser(userId);
      setActionMsg({ type: 'success', text: `'${targetUsername}' 계정이 정상 활성화(ACTIVE)되었습니다.` });
      loadData();
    } catch (e: any) {
      setActionMsg({ type: 'error', text: e.message });
    }
  };

  const handleGroupChange = async (userId: number, targetUsername: string, groupId: number) => {
    if (!canWrite) return;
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
    if (!canWrite) return;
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

  const handleDeleteUser = async (userId: number, targetUsername: string) => {
    if (!canWrite) return;
    if (targetUsername === currentUsername) {
      alert('현재 로그인 중인 본인 계정은 삭제할 수 없습니다.');
      return;
    }
    if (!window.confirm(`정말로 사용자 '${targetUsername}'을(를) 영구 삭제하시겠습니까? 관련 세션은 즉시 무효화됩니다.`)) {
      return;
    }
    setActionMsg(null);
    try {
      await deleteUser(userId);
      setActionMsg({ type: 'success', text: `사용자 '${targetUsername}'이 삭제되었습니다.` });
      loadData();
    } catch (e: any) {
      setActionMsg({ type: 'error', text: e.message });
    }
  };

  const handleOpenResetPassword = (user: UserSummary) => {
    if (!canWrite) return;
    setResetTargetUser(user);
    setResetNewPassword('');
    setShowResetModal(true);
  };

  const handleResetPasswordSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canWrite || !resetTargetUser || !resetNewPassword) return;

    setActionMsg(null);
    try {
      await resetUserPassword(resetTargetUser.id, resetNewPassword);
      setShowResetModal(false);
      setActionMsg({
        type: 'success',
        text: `사용자 '${resetTargetUser.username}'의 비밀번호가 성공적으로 재설정되었습니다.`,
      });
      loadData();
    } catch (e: any) {
      setActionMsg({ type: 'error', text: '비밀번호 재설정 실패: ' + e.message });
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h2 className="text-xl font-bold text-slate-900 flex items-center gap-2">
            <Users size={20} className="text-indigo-600" />
            사용자 및 권한 그룹 관리 (User & RBAC)
          </h2>
          <p className="text-sm text-slate-500">
            금융권 보안 규정 준수: 5회 오류 잠금 해제, 휴면 복구, 그룹별 접근 권한 매핑, 신규 사용자 생성 및 비밀번호 재설정
          </p>
        </div>

        <div className="flex items-center gap-2">
          {!canWrite ? (
            <span className="px-3 py-1.5 rounded-lg bg-amber-50 border border-amber-200 text-amber-800 text-xs font-semibold flex items-center gap-1.5 shadow-sm">
              <ShieldAlert size={14} className="text-amber-600" />
              읽기 전용 모드 (관리자 수정 권한 없음)
            </span>
          ) : (
            <button
              onClick={() => setShowAddModal(true)}
              className="px-4 py-2 bg-indigo-600 hover:bg-indigo-700 text-white rounded-lg text-xs font-bold flex items-center gap-1.5 shadow-sm transition-all"
            >
              <UserPlus size={15} />
              새 관리자 계정 등록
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

      {/* Users Table */}
      <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
        <div className="px-6 py-4 border-b border-slate-100 flex justify-between items-center bg-slate-50/50">
          <div className="flex items-center gap-2 font-bold text-xs text-slate-700">
            <Shield size={16} className="text-indigo-600" />
            등록된 관리자 계정 목록 ({users.length}명)
          </div>
          <span className="text-[11px] text-slate-500 font-medium">
            비밀번호 5회 실패 시 자동 잠금 / 90일 미접속 시 자동 휴면
          </span>
        </div>

        <table className="w-full text-left text-xs">
          <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
            <tr>
              <th className="px-6 py-3.5">사용자 ID</th>
              <th className="px-6 py-3.5">이메일</th>
              <th className="px-6 py-3.5">역할 (Role)</th>
              <th className="px-6 py-3.5">소속 그룹 (RBAC)</th>
              <th className="px-6 py-3.5">상태 (Status)</th>
              <th className="px-6 py-3.5">로그인 실패</th>
              <th className="px-6 py-3.5">마지막 로그인</th>
              {canWrite && <th className="px-6 py-3.5 text-right">작업</th>}
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 text-slate-700">
            {users.map((u) => (
              <tr key={u.id} className="hover:bg-slate-50 transition-colors">
                <td className="px-6 py-4 font-mono font-bold text-slate-900 flex items-center gap-2">
                  <span>{u.username}</span>
                  {u.username === currentUsername && (
                    <span className="bg-indigo-100 text-indigo-700 text-[10px] px-1.5 py-0.5 rounded font-semibold">
                      YOU
                    </span>
                  )}
                </td>
                <td className="px-6 py-4 font-mono text-slate-600">{u.email}</td>
                <td className="px-6 py-4">
                  <span className="font-mono font-bold text-[11px] text-indigo-600 bg-indigo-50 px-2 py-0.5 rounded">
                    {u.role}
                  </span>
                </td>
                <td className="px-6 py-4">
                  {canWrite ? (
                    <select
                      value={u.groupId || 2}
                      onChange={(e) => handleGroupChange(u.id, u.username, Number(e.target.value))}
                      className="text-xs bg-slate-50 border border-slate-200 rounded-lg px-2 py-1 font-medium text-slate-800 focus:outline-none focus:ring-2 focus:ring-indigo-500 cursor-pointer"
                    >
                      {groups.map((g) => (
                        <option key={g.id} value={g.id}>
                          {g.groupName}
                        </option>
                      ))}
                    </select>
                  ) : (
                    <span className="font-medium text-slate-700">{u.groupName || '미지정'}</span>
                  )}
                </td>
                <td className="px-6 py-4">
                  <span
                    className={`inline-flex items-center gap-1 text-[11px] font-bold px-2.5 py-0.5 rounded-full ${
                      u.status === 'ACTIVE'
                        ? 'bg-emerald-50 text-emerald-700 border border-emerald-200'
                        : u.status === 'LOCKED'
                        ? 'bg-rose-50 text-rose-700 border border-rose-200'
                        : 'bg-amber-50 text-amber-700 border border-amber-200'
                    }`}
                  >
                    {u.status === 'LOCKED' && <Lock size={11} />}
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
                {canWrite && (
                  <td className="px-6 py-4 text-right">
                    <div className="flex items-center justify-end gap-1.5">
                      {u.status === 'LOCKED' && (
                        <button
                          onClick={() => handleUnlock(u.id, u.username, false)}
                          className="px-2.5 py-1 bg-rose-600 hover:bg-rose-700 text-white rounded-lg font-bold text-xs flex items-center gap-1 shadow-sm"
                          title="계정 잠금 해제"
                        >
                          <Unlock size={12} />
                          잠금해제
                        </button>
                      )}
                      {u.status === 'DORMANT' && (
                        <button
                          onClick={() => handleUnlock(u.id, u.username, true)}
                          className="px-2.5 py-1 bg-amber-600 hover:bg-amber-700 text-white rounded-lg font-bold text-xs flex items-center gap-1 shadow-sm"
                          title="휴면 복구"
                        >
                          <RefreshCw size={12} />
                          휴면복구
                        </button>
                      )}
                      <button
                        onClick={() => handleOpenResetPassword(u)}
                        className="p-1.5 text-slate-500 hover:text-indigo-600 hover:bg-slate-100 rounded-lg transition-colors"
                        title="비밀번호 초기화"
                      >
                        <KeyRound size={14} />
                      </button>
                      {u.username !== currentUsername && (
                        <button
                          onClick={() => handleDeleteUser(u.id, u.username)}
                          className="p-1.5 text-slate-400 hover:text-rose-600 hover:bg-rose-50 rounded-lg transition-colors"
                          title="사용자 삭제"
                        >
                          <Trash2 size={14} />
                        </button>
                      )}
                    </div>
                  </td>
                )}
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {/* Add User Modal */}
      {showAddModal && (
        <div className="fixed inset-0 bg-slate-900/60 backdrop-blur-sm z-50 flex items-center justify-center p-4">
          <div className="bg-white rounded-2xl max-w-md w-full p-6 shadow-2xl border border-slate-200 animate-in fade-in zoom-in-95">
            <h3 className="text-base font-bold text-slate-900 mb-1 flex items-center gap-2">
              <UserPlus size={18} className="text-indigo-600" />
              신규 관리자 계정 등록
            </h3>
            <p className="text-xs text-slate-500 mb-4">
              금융권 비밀번호 복잡도(8자 이상, 대소문자/숫자/특수문자 3종 이상 조합)가 엄격히 적용됩니다.
            </p>

            <form onSubmit={handleCreateUser} className="space-y-4">
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">아이디 (ID) *</label>
                <input
                  type="text"
                  value={newUsername}
                  onChange={(e) => setNewUsername(e.target.value)}
                  placeholder="예: operator2"
                  className="w-full px-3 py-2 border border-slate-200 rounded-xl text-xs font-mono text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                  required
                />
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">
                  초기 비밀번호 (금융권 복잡도 규칙) *
                </label>
                <input
                  type="password"
                  value={newPassword}
                  onChange={(e) => setNewPassword(e.target.value)}
                  placeholder="예: SecPass2026!#"
                  className="w-full px-3 py-2 border border-slate-200 rounded-xl text-xs font-mono text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                  required
                />
                <p className="text-[10px] text-slate-400 mt-1">
                  • 8자 이상, 영문 대소문자, 숫자, 특수문자 중 3종류 이상 조합 필수 (아이디 포함 불가)
                </p>
              </div>

              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">이메일 *</label>
                <input
                  type="email"
                  value={newEmail}
                  onChange={(e) => setNewEmail(e.target.value)}
                  placeholder="operator2@daram.io"
                  className="w-full px-3 py-2 border border-slate-200 rounded-xl text-xs font-mono text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                  required
                />
              </div>

              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block text-xs font-bold text-slate-700 mb-1">역할 (Role)</label>
                  <select
                    value={newRole}
                    onChange={(e) => setNewRole(e.target.value)}
                    className="w-full px-3 py-2 border border-slate-200 rounded-xl text-xs bg-slate-50 font-bold text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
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
                    className="w-full px-3 py-2 border border-slate-200 rounded-xl text-xs bg-slate-50 font-bold text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                  >
                    {groups.map((g) => (
                      <option key={g.id} value={g.id}>
                        {g.groupName}
                      </option>
                    ))}
                  </select>
                </div>
              </div>

              <div className="flex gap-2 pt-3 border-t border-slate-100">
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

      {/* Reset Password Modal */}
      {showResetModal && resetTargetUser && (
        <div className="fixed inset-0 bg-slate-900/60 backdrop-blur-sm z-50 flex items-center justify-center p-4">
          <div className="bg-white rounded-2xl max-w-md w-full p-6 shadow-2xl border border-slate-200 animate-in fade-in zoom-in-95">
            <h3 className="text-base font-bold text-slate-900 mb-1 flex items-center gap-2">
              <KeyRound size={18} className="text-indigo-600" />
              비밀번호 강제 재설정
            </h3>
            <p className="text-xs text-slate-500 mb-4">
              관리자 권한으로 <b>'{resetTargetUser.username}'</b> 계정의 비밀번호를 재설정합니다.
            </p>

            <form onSubmit={handleResetPasswordSubmit} className="space-y-4">
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">
                  새 비밀번호 (금융권 복잡도 규칙) *
                </label>
                <input
                  type="password"
                  required
                  value={resetNewPassword}
                  onChange={(e) => setResetNewPassword(e.target.value)}
                  placeholder="예: NewPass2026!#"
                  className="w-full px-3 py-2 border border-slate-200 rounded-xl text-xs font-mono text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                />
                <p className="text-[10px] text-slate-400 mt-1">
                  • 8자 이상, 대소문자/숫자/특수문자 중 3종류 이상 조합 필수 (기존 활성 세션은 즉시 만료됩니다)
                </p>
              </div>

              <div className="flex gap-2 pt-3 border-t border-slate-100">
                <button
                  type="button"
                  onClick={() => setShowResetModal(false)}
                  className="w-1/3 py-2.5 bg-slate-100 hover:bg-slate-200 text-slate-700 rounded-xl text-xs font-bold"
                >
                  취소
                </button>
                <button
                  type="submit"
                  className="w-2/3 py-2.5 bg-indigo-600 hover:bg-indigo-700 text-white rounded-xl text-xs font-bold shadow-md shadow-indigo-600/30"
                >
                  비밀번호 재설정 완료
                </button>
              </div>
            </form>
          </div>
        </div>
      )}
    </div>
  );
};
