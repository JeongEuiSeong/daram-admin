import React, { useCallback, useEffect, useState } from 'react';
import { AuthSessionUser, Project, ProjectRole, UserSummary } from '../types';
import {
  fetchUsers,
  unlockUser,
  createUser,
  deleteUser,
  issueTemporaryPassword,
  resetUserOtp,
  addProjectMember,
  changeProjectMemberRole,
  revokeProjectMember,
  lookupUser,
  fetchUserMcpKeys,
  revokeUserMcpKey,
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
  UserCog,
  Search,
  Smartphone,
  Copy,
  Bot,
} from 'lucide-react';
import { Button } from '../components/Button';
import { McpKeyList } from '../components/McpKeysPanel';
import { navLabel } from '../navigation';
import { ROLE_LABELS } from '../components/Sidebar';

interface UserManagementProps {
  currentUser: AuthSessionUser;
  /** 현재 사용자가 볼 수 있는 ACTIVE 프로젝트 목록 */
  projects: Project[];
}

type RoleChoice = ProjectRole | '';

const roleLabel = (r: ProjectRole) => (r === 'OPERATOR' ? '운영자' : '조회자');

/** 사용자의 MCP 키 목록·폐기 (최고 관리자). 원문 키는 볼 수 없다. */
const UserMcpKeysModal: React.FC<{ user: UserSummary; onClose: () => void; onRevoked: () => void }> = ({ user, onClose, onRevoked }) => {
  const load = useCallback(() => fetchUserMcpKeys(user.id), [user.id]);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') onClose(); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [onClose]);

  return (
    <div className="fixed inset-0 bg-slate-900/60 backdrop-blur-sm z-50 flex items-center justify-center p-4">
      <div role="dialog" aria-modal="true" aria-labelledby="user-mcp-keys-title"
        className="bg-white rounded-2xl max-w-lg w-full p-6 shadow-2xl border border-slate-200 space-y-4">
        <div>
          <h3 id="user-mcp-keys-title" className="text-base font-bold text-slate-900 mb-1 flex items-center gap-2">
            <Bot size={18} className="text-indigo-600" />
            MCP 키
          </h3>
          <p className="text-xs text-slate-500">
            <b>'{user.username}'</b>이(가) 발급한 키입니다. 키 원문은 볼 수 없습니다.
          </p>
        </div>
        <McpKeyList load={load} revoke={(keyId) => revokeUserMcpKey(user.id, keyId)} onRevoked={onRevoked} />
        <div className="flex justify-end pt-3 border-t border-slate-100">
          <Button autoFocus onClick={onClose}>닫기</Button>
        </div>
      </div>
    </div>
  );
};

export const UserManagementPage: React.FC<UserManagementProps> = ({ currentUser, projects }) => {
  const currentUsername = currentUser.username;
  const isSuper = currentUser.role === 'SUPER_ADMIN';
  // 위임 가능한 프로젝트: 최고관리자는 전체 ACTIVE, 운영자는 본인이 OPERATOR인 프로젝트
  const manageableProjects = projects.filter(
    (p) => p.status !== 'ARCHIVED' && (isSuper || currentUser.projectRoles?.[p.projectKey] === 'OPERATOR')
  );
  const canWrite = isSuper || manageableProjects.length > 0;
  const [users, setUsers] = useState<UserSummary[]>([]);
  const [loading, setLoading] = useState(true);
  const [showAddModal, setShowAddModal] = useState(false);
  const [actionMsg, setActionMsg] = useState<{ type: 'success' | 'error'; text: string } | null>(null);

  // New user form state
  const [newUsername, setNewUsername] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [newEmail, setNewEmail] = useState('');
  const [newSuperAdmin, setNewSuperAdmin] = useState(false);
  const [newMemberships, setNewMemberships] = useState<Record<string, RoleChoice>>({});

  // 역할 편집 모달 (프로젝트별 추가/변경/회수)
  const [roleTarget, setRoleTarget] = useState<UserSummary | null>(null);
  const [roleDraft, setRoleDraft] = useState<Record<string, RoleChoice>>({});
  const [roleSaving, setRoleSaving] = useState(false);

  // 기존 사용자 추가 모달 (정확한 아이디 입력 -> lookup -> 역할 선택)
  const [showExistingModal, setShowExistingModal] = useState(false);
  const [exProject, setExProject] = useState('');
  const [exUsername, setExUsername] = useState('');
  const [exFound, setExFound] = useState<{ id: number; username: string } | null>(null);
  const [exError, setExError] = useState<string | null>(null);
  const [exRole, setExRole] = useState<ProjectRole>('VIEWER');

  // Reset password modal state
  const [showResetModal, setShowResetModal] = useState(false);
  const [resetTargetUser, setResetTargetUser] = useState<UserSummary | null>(null);
  const [issuedPassword, setIssuedPassword] = useState<string | null>(null);
  const [issuing, setIssuing] = useState(false);
  const [copied, setCopied] = useState(false);

  const [mcpKeysTarget, setMcpKeysTarget] = useState<UserSummary | null>(null);
  const closeMcpKeys = useCallback(() => setMcpKeysTarget(null), []);

  const loadData = async () => {
    setLoading(true);
    try {
      setUsers(await fetchUsers());
    } catch (e: any) {
      setActionMsg({ type: 'error', text: '사용자 목록을 불러오지 못했습니다: ' + e.message });
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadData();
  }, []);

  const handleUnlock = async (userId: number, targetUsername: string, isDormant: boolean) => {
    if (!canWrite) return;
    const actionLabel = isDormant ? '휴면 해제' : '계정 잠금 해제';
    if (!window.confirm(`정말로 사용자 '${targetUsername}'의 ${actionLabel}을(를) 진행하시겠습니까?`)) return;
    setActionMsg(null);
    try {
      await unlockUser(userId);
      setActionMsg({ type: 'success', text: `'${targetUsername}' 계정을 다시 사용할 수 있게 되었습니다.` });
      loadData();
    } catch (e: any) {
      setActionMsg({ type: 'error', text: e.message });
    }
  };

  const handleCreateUser = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!canWrite) return;
    setActionMsg(null);
    const memberships = Object.entries(newMemberships)
      .filter(([, r]) => r !== '')
      .map(([projectKey, role]) => ({ projectKey, role: role as ProjectRole }));
    if (!newSuperAdmin && memberships.length === 0) {
      setActionMsg({ type: 'error', text: '프로젝트별 역할을 1개 이상 선택하세요.' });
      return;
    }
    try {
      await createUser({
        username: newUsername,
        password: newPassword,
        email: newEmail,
        memberships: newSuperAdmin ? [] : memberships,
        superAdmin: newSuperAdmin,
      });
      setShowAddModal(false);
      setNewUsername('');
      setNewPassword('');
      setNewEmail('');
      setNewSuperAdmin(false);
      setNewMemberships({});
      setActionMsg({ type: 'success', text: `새 사용자 '${newUsername}'이 등록되었습니다.` });
      loadData();
    } catch (e: any) {
      setActionMsg({ type: 'error', text: e.message });
    }
  };

  const openRoleEditor = (u: UserSummary) => {
    const draft: Record<string, RoleChoice> = {};
    manageableProjects.forEach((p) => {
      draft[p.projectKey] = u.projectRoles?.[p.projectKey] ?? '';
    });
    setRoleDraft(draft);
    setRoleTarget(u);
  };

  const handleSaveRoles = async () => {
    if (!roleTarget || roleSaving) return;
    setRoleSaving(true);
    setActionMsg(null);
    const failures: string[] = [];
    let changed = 0;
    for (const p of manageableProjects) {
      const before = (roleTarget.projectRoles?.[p.projectKey] ?? '') as RoleChoice;
      const after = (roleDraft[p.projectKey] ?? '') as RoleChoice;
      if (before === after) continue;
      if (!isSuper && before === 'OPERATOR') continue; // R12: 서버도 403 — UI 에서는 읽기 전용
      try {
        if (before === '' && after !== '') await addProjectMember(p.projectKey, roleTarget.username, after);
        else if (before !== '' && after === '') await revokeProjectMember(p.projectKey, roleTarget.id);
        else if (after !== '') await changeProjectMemberRole(p.projectKey, roleTarget.id, after);
        changed++;
      } catch (e: any) {
        failures.push(`${p.projectKey}: ${e.message}`);
      }
    }
    setRoleSaving(false);
    setRoleTarget(null);
    setActionMsg(
      failures.length > 0
        ? { type: 'error', text: `일부 변경 실패 (${changed}건 성공) — ${failures.join(' / ')}` }
        : { type: 'success', text: `'${roleTarget.username}'의 프로젝트 역할이 변경되었습니다. (${changed}건)` }
    );
    loadData();
  };

  const openExistingModal = () => {
    setExProject(manageableProjects[0]?.projectKey ?? '');
    setExUsername('');
    setExFound(null);
    setExError(null);
    setExRole('VIEWER');
    setShowExistingModal(true);
  };

  const handleLookup = async () => {
    if (!exProject || !exUsername.trim()) return;
    setExError(null);
    setExFound(null);
    try {
      setExFound(await lookupUser(exProject, exUsername.trim()));
    } catch (e: any) {
      setExError('사용자를 찾을 수 없습니다.');
    }
  };

  const handleAddExisting = async () => {
    if (!exFound || !exProject) return;
    setExError(null);
    try {
      await addProjectMember(exProject, exFound.username, exRole);
      setShowExistingModal(false);
      setActionMsg({ type: 'success', text: `'${exFound.username}'을(를) ${exProject} 프로젝트의 ${roleLabel(exRole)}로 추가했습니다.` });
      loadData();
    } catch (e: any) {
      setExError(e.message);
    }
  };

  const handleDeleteUser = async (userId: number, targetUsername: string) => {
    if (!canWrite) return;
    if (targetUsername === currentUsername) {
      alert('현재 로그인 중인 본인 계정은 삭제할 수 없습니다.');
      return;
    }
    if (!window.confirm(`정말로 사용자 '${targetUsername}'을(를) 삭제하시겠습니까? 삭제하면 되돌릴 수 없고, 로그인 중인 세션도 바로 끊깁니다.`)) {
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
    if (!isSuper || user.username === currentUsername) return;
    setResetTargetUser(user);
    setIssuedPassword(null);
    setCopied(false);
    setShowResetModal(true);
  };

  const closeResetModal = () => {
    setShowResetModal(false);
    setIssuedPassword(null);
    setResetTargetUser(null);
  };

  const handleIssueTemporaryPassword = async () => {
    if (!resetTargetUser) return;
    setActionMsg(null);
    setIssuing(true);
    try {
      setIssuedPassword(await issueTemporaryPassword(resetTargetUser.id));
      loadData();
    } catch (e: any) {
      setActionMsg({ type: 'error', text: '임시 비밀번호를 발급하지 못했습니다: ' + e.message });
      closeResetModal();
    } finally {
      setIssuing(false);
    }
  };

  const handleCopyIssued = async () => {
    if (!issuedPassword) return;
    try {
      await navigator.clipboard.writeText(issuedPassword);
      setCopied(true);
    } catch {
      setCopied(false);
    }
  };

  const handleResetOtp = async (user: UserSummary) => {
    if (!isSuper || user.username === currentUsername) return;
    if (!window.confirm(`'${user.username}'의 OTP 등록을 초기화할까요?\n로그인 중이면 바로 로그아웃되고, 다음 로그인 때 QR로 다시 등록합니다.`)) return;
    setActionMsg(null);
    try {
      await resetUserOtp(user.id);
      setActionMsg({ type: 'success', text: `'${user.username}'의 OTP 등록을 초기화했습니다. 다음 로그인 때 다시 등록합니다.` });
      loadData();
    } catch (e: any) {
      setActionMsg({ type: 'error', text: 'OTP를 초기화하지 못했습니다: ' + e.message });
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <h2 className="text-xl font-bold text-slate-900 flex items-center gap-2">
            <Users size={20} className="text-indigo-600" />
            {navLabel('user-management')}
          </h2>
          <p className="text-sm text-slate-500">
            프로젝트별 역할(운영자/조회자)을 지정하고, 새 사용자를 만들거나 기존 사용자를 프로젝트에 추가합니다{isSuper ? '. 잠금 해제, 휴면 해제, 비밀번호 변경도 여기서 합니다' : ''}.
          </p>
        </div>

        <div className="flex items-center gap-2">
          {!canWrite ? (
            <span className="px-3 py-1.5 rounded-lg bg-amber-50 border border-amber-200 text-amber-800 text-xs font-semibold flex items-center gap-1.5 shadow-sm">
              <ShieldAlert size={14} className="text-amber-600" />
              조회만 가능 (변경 권한 없음)
            </span>
          ) : (
            <>
              <Button
                onClick={openExistingModal}
                disabled={manageableProjects.length === 0}
                icon={<Search size={15} />}
              >
                기존 사용자 추가
              </Button>
              <Button variant="primary" onClick={() => setShowAddModal(true)} icon={<UserPlus size={15} />}>
                새 사용자 등록
              </Button>
            </>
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
          <Button size="sm" onClick={() => setActionMsg(null)} icon={<X size={14} />} title="닫기" aria-label="닫기" />
        </div>
      )}

      {/* Users Table */}
      <div className="bg-white rounded-xl border border-slate-200 shadow-sm overflow-hidden">
        <div className="px-6 py-4 border-b border-slate-100 flex justify-between items-center bg-slate-50/50">
          <div className="flex items-center gap-2 font-bold text-xs text-slate-700">
            <Shield size={16} className="text-indigo-600" />
            등록된 사용자 ({users.length}명)
          </div>
          <span className="text-[11px] text-slate-500 font-medium">
            비밀번호를 5번 틀리면 잠기고, 90일 동안 접속하지 않으면 휴면 상태가 됩니다
          </span>
        </div>

        <table className="w-full text-left text-xs">
          <thead className="bg-slate-50 border-b border-slate-200 text-slate-500 uppercase tracking-wider font-semibold">
            <tr>
              <th className="px-6 py-3.5">사용자 ID</th>
              <th className="px-6 py-3.5">이메일</th>
              <th className="px-6 py-3.5">프로젝트 역할</th>
              <th className="px-6 py-3.5">상태</th>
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
                    <span className="bg-indigo-100 text-indigo-700 text-[11px] px-1.5 py-0.5 rounded font-semibold">
                      나
                    </span>
                  )}
                </td>
                <td className="px-6 py-4 font-mono text-slate-600">{u.email}</td>
                <td className="px-6 py-4">
                  {u.role === 'SUPER_ADMIN' ? (
                    <span className="font-mono font-bold text-[11px] text-purple-700 bg-purple-50 px-2 py-0.5 rounded">
                      {ROLE_LABELS.SUPER_ADMIN}
                    </span>
                  ) : Object.keys(u.projectRoles ?? {}).length === 0 ? (
                    <span className="text-slate-500">-</span>
                  ) : (
                    <div className="flex flex-wrap gap-1">
                      {Object.entries(u.projectRoles).map(([key, role]) => (
                        <span
                          key={key}
                          className={`font-mono text-[11px] font-bold px-2 py-0.5 rounded border ${
                            role === 'OPERATOR'
                              ? 'bg-indigo-50 text-indigo-700 border-indigo-200'
                              : 'bg-slate-100 text-slate-600 border-slate-200'
                          }`}
                        >
                          {key} · {roleLabel(role)}
                        </span>
                      ))}
                    </div>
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
                    {u.status === 'ACTIVE' ? '사용 중' : u.status === 'LOCKED' ? '잠김' : u.status === 'DORMANT' ? '휴면' : u.status}
                  </span>
                </td>
                <td className="px-6 py-4 font-mono font-bold">
                  {u.failedLoginAttempts == null ? (
                    <span className="text-slate-500">-</span>
                  ) : (
                    <span className={u.failedLoginAttempts >= 5 ? 'text-rose-600' : 'text-slate-600'}>
                      {u.failedLoginAttempts} / 5회
                    </span>
                  )}
                </td>
                <td className="px-6 py-4 font-mono text-[11px] text-slate-500">
                  {u.lastLoginAt ? new Date(u.lastLoginAt).toLocaleString('ko-KR') : isSuper ? '접속 기록 없음' : '-'}
                </td>
                {canWrite && (
                  <td className="px-6 py-4 text-right">
                    <div className="flex items-center justify-end gap-1.5">
                      {u.role !== 'SUPER_ADMIN' && u.username !== currentUsername && (
                        <Button size="sm" onClick={() => openRoleEditor(u)} icon={<UserCog size={12} />} title="프로젝트별 역할 편집">
                          역할 편집
                        </Button>
                      )}
                      {isSuper && (
                        <Button size="sm" onClick={() => setMcpKeysTarget(u)} icon={<Bot size={12} />}
                          title="MCP 키 보기와 폐기" aria-label={`${u.username} MCP 키 ${u.activeMcpKeyCount ?? 0}개`}
                          className="whitespace-nowrap">
                          MCP 키 {u.activeMcpKeyCount ?? 0}개
                        </Button>
                      )}
                      {isSuper && u.status === 'LOCKED' && (
                        <Button
                          size="sm"
                          variant="primary"
                          onClick={() => handleUnlock(u.id, u.username, false)}
                          icon={<Unlock size={12} />}
                          title="계정 잠금 해제"
                        >
                          잠금 해제
                        </Button>
                      )}
                      {isSuper && u.status === 'DORMANT' && (
                        <Button
                          size="sm"
                          variant="primary"
                          onClick={() => handleUnlock(u.id, u.username, true)}
                          icon={<RefreshCw size={12} />}
                          title="휴면 상태 해제"
                        >
                          휴면 해제
                        </Button>
                      )}
                      {isSuper && u.username !== currentUsername && (
                        <>
                          <Button
                            size="sm"
                            onClick={() => handleOpenResetPassword(u)}
                            icon={<KeyRound size={14} />}
                            title="임시 비밀번호 발급"
                            aria-label="임시 비밀번호 발급"
                          />
                          <Button
                            size="sm"
                            onClick={() => handleResetOtp(u)}
                            icon={<Smartphone size={14} />}
                            title="OTP 초기화"
                            aria-label="OTP 초기화"
                          />
                        </>
                      )}
                      {isSuper && u.username !== currentUsername && (
                        <Button
                          size="sm"
                          variant="danger"
                          onClick={() => handleDeleteUser(u.id, u.username)}
                          icon={<Trash2 size={14} />}
                          title="사용자 삭제"
                          aria-label="사용자 삭제"
                        />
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
              새 사용자 등록
            </h3>
            <p className="text-xs text-slate-500 mb-4">
              비밀번호는 8자 이상이어야 하고, 영문 대·소문자, 숫자, 특수문자 중 3종류 이상을 섞어야 합니다.
            </p>

            <form onSubmit={handleCreateUser} className="space-y-4">
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">아이디 *</label>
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
                  처음 쓸 비밀번호 *
                </label>
                <input
                  type="password"
                  value={newPassword}
                  onChange={(e) => setNewPassword(e.target.value)}
                  placeholder="예: SecPass2026!#"
                  className="w-full px-3 py-2 border border-slate-200 rounded-xl text-xs font-mono text-slate-900 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                  required
                />
                <p className="text-[11px] text-slate-500 mt-1">
                  • 8자 이상, 영문 대·소문자, 숫자, 특수문자 중 3종류 이상을 섞어야 합니다. 아이디는 넣을 수 없습니다.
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

              {isSuper && (
                <label className="flex items-center gap-2 text-xs font-bold text-slate-700">
                  <input
                    type="checkbox"
                    checked={newSuperAdmin}
                    onChange={(e) => setNewSuperAdmin(e.target.checked)}
                  />
                  최고관리자로 만들기 (프로젝트별 역할 없이 모든 권한)
                </label>
              )}

              {!newSuperAdmin && (
                <div>
                  <label className="block text-xs font-bold text-slate-700 mb-1">프로젝트별 역할 * (1개 이상 선택)</label>
                  <div className="border border-slate-200 rounded-xl divide-y divide-slate-100 max-h-40 overflow-y-auto">
                    {manageableProjects.map((p) => (
                      <div key={p.projectKey} className="flex items-center justify-between px-3 py-2 text-xs">
                        <span className="font-mono text-slate-700">{p.projectKey}</span>
                        <select
                          value={newMemberships[p.projectKey] ?? ''}
                          onChange={(e) =>
                            setNewMemberships((prev) => ({ ...prev, [p.projectKey]: e.target.value as RoleChoice }))
                          }
                          className="border border-slate-200 rounded-lg px-2 py-1 bg-slate-50 font-medium"
                        >
                          <option value="">없음</option>
                          {isSuper && <option value="OPERATOR">운영자</option>}
                          <option value="VIEWER">조회자</option>
                        </select>
                      </div>
                    ))}
                    {manageableProjects.length === 0 && (
                      <div className="px-3 py-3 text-xs text-slate-500">역할을 지정할 수 있는 프로젝트가 없습니다.</div>
                    )}
                  </div>
                  {!isSuper && (
                    <p className="text-[11px] text-slate-500 mt-1">운영자 권한은 최고관리자만 부여할 수 있습니다.</p>
                  )}
                </div>
              )}

              <div className="flex gap-2 pt-3 border-t border-slate-100">
                <Button className="w-1/3 justify-center" onClick={() => setShowAddModal(false)}>취소</Button>
                <Button type="submit" variant="primary" className="w-2/3 justify-center">
                  사용자 등록
                </Button>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* Role Edit Modal */}
      {roleTarget && (
        <div className="fixed inset-0 bg-slate-900/60 backdrop-blur-sm z-50 flex items-center justify-center p-4">
          <div className="bg-white rounded-2xl max-w-md w-full p-6 shadow-2xl border border-slate-200">
            <h3 className="text-base font-bold text-slate-900 mb-1 flex items-center gap-2">
              <UserCog size={18} className="text-indigo-600" />
              프로젝트 역할 편집
            </h3>
            <p className="text-xs text-slate-500 mb-4">
              <b>'{roleTarget.username}'</b>의 프로젝트별 역할을 지정합니다. '없음'을 선택하면 해당 프로젝트 접근 권한이 사라집니다.
            </p>
            <div className="border border-slate-200 rounded-xl divide-y divide-slate-100 max-h-64 overflow-y-auto">
              {manageableProjects.map((p) => {
                // R12: 운영자(비 SUPER_ADMIN)는 대상의 OPERATOR 멤버십을 변경·회수할 수 없다 (읽기 전용 표시)
                const locked = !isSuper && roleTarget.projectRoles?.[p.projectKey] === 'OPERATOR';
                return (
                  <div key={p.projectKey} className="px-3 py-2 text-xs">
                    <div className="flex items-center justify-between">
                      <span className="font-mono text-slate-700">{p.projectKey}</span>
                      {locked ? (
                        <span className="font-mono text-[11px] font-bold px-2 py-1 rounded border bg-indigo-50 text-indigo-700 border-indigo-200">
                          운영자 · 변경 불가
                        </span>
                      ) : (
                        <select
                          value={roleDraft[p.projectKey] ?? ''}
                          onChange={(e) => setRoleDraft((prev) => ({ ...prev, [p.projectKey]: e.target.value as RoleChoice }))}
                          className="border border-slate-200 rounded-lg px-2 py-1 bg-slate-50 font-medium"
                        >
                          <option value="">없음 (권한 회수)</option>
                          {isSuper && <option value="OPERATOR">운영자</option>}
                          <option value="VIEWER">조회자</option>
                        </select>
                      )}
                    </div>
                    {locked && (
                      <p className="text-[11px] text-slate-500 mt-1">운영자 권한은 최고관리자만 변경할 수 있습니다.</p>
                    )}
                  </div>
                );
              })}
            </div>
            <div className="flex gap-2 pt-4 mt-4 border-t border-slate-100">
              <Button className="w-1/3 justify-center" onClick={() => setRoleTarget(null)}>취소</Button>
              <Button variant="primary" className="w-2/3 justify-center" onClick={handleSaveRoles} disabled={roleSaving}>
                {roleSaving ? '저장 중...' : '변경 사항 저장'}
              </Button>
            </div>
          </div>
        </div>
      )}

      {/* Add Existing User Modal */}
      {showExistingModal && (
        <div className="fixed inset-0 bg-slate-900/60 backdrop-blur-sm z-50 flex items-center justify-center p-4">
          <div className="bg-white rounded-2xl max-w-md w-full p-6 shadow-2xl border border-slate-200">
            <h3 className="text-base font-bold text-slate-900 mb-1 flex items-center gap-2">
              <Search size={18} className="text-indigo-600" />
              기존 사용자 프로젝트 추가
            </h3>
            <p className="text-xs text-slate-500 mb-4">
              추가할 사용자의 아이디를 정확히 입력하세요. 목록에서 찾는 기능은 없습니다.
            </p>
            <div className="space-y-4">
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">프로젝트</label>
                <select
                  value={exProject}
                  onChange={(e) => setExProject(e.target.value)}
                  className="w-full px-3 py-2 border border-slate-200 rounded-xl text-xs bg-slate-50 font-mono"
                >
                  {manageableProjects.map((p) => (
                    <option key={p.projectKey} value={p.projectKey}>
                      {p.projectKey}
                    </option>
                  ))}
                </select>
              </div>
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">아이디 (정확히 입력)</label>
                <div className="flex gap-2">
                  <input
                    type="text"
                    value={exUsername}
                    onChange={(e) => {
                      setExUsername(e.target.value);
                      setExFound(null);
                      setExError(null);
                    }}
                    className="flex-1 px-3 py-2 border border-slate-200 rounded-xl text-xs font-mono focus:outline-none focus:ring-2 focus:ring-indigo-500"
                  />
                  <Button onClick={handleLookup} disabled={!exUsername.trim()}>
                    확인
                  </Button>
                </div>
                {exFound && (
                  <p className="text-[11px] text-emerald-700 mt-1 flex items-center gap-1">
                    <Check size={12} /> '{exFound.username}' 사용자를 확인했습니다.
                  </p>
                )}
                {exError && <p className="text-[11px] text-rose-600 mt-1">{exError}</p>}
              </div>
              <div>
                <label className="block text-xs font-bold text-slate-700 mb-1">역할</label>
                <select
                  value={exRole}
                  onChange={(e) => setExRole(e.target.value as ProjectRole)}
                  className="w-full px-3 py-2 border border-slate-200 rounded-xl text-xs bg-slate-50 font-bold"
                >
                  {isSuper && <option value="OPERATOR">운영자</option>}
                  <option value="VIEWER">조회자</option>
                </select>
                {!isSuper && (
                  <p className="text-[11px] text-slate-500 mt-1">운영자 권한은 최고관리자만 부여할 수 있습니다.</p>
                )}
              </div>
              <div className="flex gap-2 pt-3 border-t border-slate-100">
                <Button className="w-1/3 justify-center" onClick={() => setShowExistingModal(false)}>취소</Button>
                <Button variant="primary" className="w-2/3 justify-center" onClick={handleAddExisting} disabled={!exFound}>
                  프로젝트에 추가
                </Button>
              </div>
            </div>
          </div>
        </div>
      )}

      {mcpKeysTarget && <UserMcpKeysModal user={mcpKeysTarget} onClose={closeMcpKeys} onRevoked={loadData} />}

      {/* 임시 비밀번호 발급 */}
      {showResetModal && resetTargetUser && (
        <div className="fixed inset-0 bg-slate-900/60 backdrop-blur-sm z-50 flex items-center justify-center p-4">
          <div role="dialog" aria-modal="true" className="bg-white rounded-2xl max-w-md w-full p-6 shadow-2xl border border-slate-200">
            <h3 className="text-base font-bold text-slate-900 mb-1 flex items-center gap-2">
              <KeyRound size={18} className="text-indigo-600" />
              임시 비밀번호 발급
            </h3>

            {!issuedPassword ? (
              <>
                <p className="text-xs text-slate-600 mb-4 leading-relaxed">
                  <b>'{resetTargetUser.username}'</b> 계정에 임시 비밀번호를 발급합니다.
                  로그인 중이면 바로 로그아웃되고, 사용자는 <b>24시간 안에</b> 임시 비밀번호로 로그인해 새 비밀번호로 바꿔야 합니다.
                  잠김·휴면 상태는 바뀌지 않으니 필요하면 먼저 해제하세요.
                </p>
                <div className="flex gap-2 pt-3 border-t border-slate-100">
                  <Button className="w-1/3 justify-center" onClick={closeResetModal} disabled={issuing}>취소</Button>
                  <Button variant="primary" className="w-2/3 justify-center" onClick={handleIssueTemporaryPassword} disabled={issuing}>
                    {issuing ? '발급 중...' : '임시 비밀번호 발급'}
                  </Button>
                </div>
              </>
            ) : (
              <>
                <p className="text-xs text-slate-600 mb-3">
                  아래 값은 <b>지금 한 번만</b> 보입니다. 사내 메신저나 구두로 직접 전달하세요.
                </p>
                <div className="flex items-center gap-2 mb-3">
                  <code className="flex-1 font-mono text-sm font-bold text-indigo-700 bg-slate-50 border border-slate-200 rounded-lg px-3 py-2 select-all break-all">
                    {issuedPassword}
                  </code>
                  <Button size="sm" onClick={handleCopyIssued} icon={copied ? <Check size={12} /> : <Copy size={12} />}>
                    {copied ? '복사됨' : '복사'}
                  </Button>
                </div>
                <p className="text-[11px] text-slate-500 mb-4">
                  임시 비밀번호만으로는 로그인할 수 없고 본인 OTP가 함께 필요합니다. 24시간이 지나면 다시 발급해야 합니다.
                </p>
                <Button variant="primary" className="w-full justify-center" onClick={closeResetModal}>닫기</Button>
              </>
            )}
          </div>
        </div>
      )}
    </div>
  );
};
