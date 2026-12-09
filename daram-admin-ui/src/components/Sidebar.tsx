import React from 'react';
import {
  LayoutDashboard,
  Layers,
  FileEdit,
  History,
  Flag,
  Sliders,
  KeyRound,
  Activity,
  Terminal,
  ShieldAlert,
  Users,
  LogOut,
  ShieldCheck,
  Clock,
  FolderKanban,
} from 'lucide-react';
import { AuthSessionUser } from '../types';

export type NavTab =
  | 'dashboard'
  | 'api-config'
  | 'draft-publish'
  | 'snapshots'
  | 'feature-flags'
  | 'system-policies'
  | 'secrets'
  | 'batches'
  | 'monitoring'
  | 'test-console'
  | 'audit-logs'
  | 'user-management'
  | 'project-management';

interface SidebarProps {
  currentTab: NavTab;
  onSelectTab: (tab: NavTab) => void;
  currentUser: AuthSessionUser;
  onLogout: () => void;
}

export const Sidebar: React.FC<SidebarProps> = ({ currentTab, onSelectTab, currentUser, onLogout }) => {
  const allNavItems: { id: NavTab; menuCode: string; label: string; icon: React.ReactNode }[] = [
    { id: 'dashboard', menuCode: 'DASHBOARD', label: '대시보드 (Dashboard)', icon: <LayoutDashboard size={18} /> },
    { id: 'api-config', menuCode: 'SYSTEM_API', label: '외부 연동 & API 관리', icon: <Layers size={18} /> },
    { id: 'draft-publish', menuCode: 'DRAFT_PUBLISH', label: '설정 Draft & 배포 승인', icon: <FileEdit size={18} /> },
    { id: 'snapshots', menuCode: 'SNAPSHOTS', label: '스냅샷 버전 & 롤백', icon: <History size={18} /> },
    { id: 'feature-flags', menuCode: 'FEATURE_FLAGS', label: 'Feature Flags', icon: <Flag size={18} /> },
    { id: 'system-policies', menuCode: 'SYSTEM_POLICIES', label: 'System Policies', icon: <Sliders size={18} /> },
    { id: 'secrets', menuCode: 'SECRETS', label: '시크릿 참조 관리', icon: <KeyRound size={18} /> },
    { id: 'batches', menuCode: 'BATCH_GOVERNANCE', label: '배치 거버넌스 (Batch)', icon: <Clock size={18} /> },
    { id: 'monitoring', menuCode: 'MONITORING', label: 'API 모니터링 & 페이로드', icon: <Activity size={18} /> },
    { id: 'test-console', menuCode: 'TEST_CONSOLE', label: 'API 테스트 콘솔', icon: <Terminal size={18} /> },
    { id: 'audit-logs', menuCode: 'AUDIT_LOGS', label: '감사 및 접근 이력', icon: <ShieldAlert size={18} /> },
    { id: 'user-management', menuCode: 'USER_MANAGEMENT', label: '사용자 & 권한 관리', icon: <Users size={18} /> },
    { id: 'project-management', menuCode: 'PROJECT_MANAGEMENT', label: '프로젝트 관리', icon: <FolderKanban size={18} /> },
  ];

  // RBAC: 사용자의 allowedMenus에 포함된 메뉴만 필터링 (최고 관리자는 전체 허용)
  const allowedCodeSet = new Set(currentUser.allowedMenus?.map((m) => m.menuCode) || []);
  const visibleNavItems = currentUser.role === 'SUPER_ADMIN'
    ? allNavItems
    : allNavItems.filter((item) => allowedCodeSet.has(item.menuCode));

  return (
    <aside className="w-64 bg-slate-900 text-slate-300 flex flex-col shrink-0 border-r border-slate-800">
      <div className="p-5 border-b border-slate-800 flex items-center gap-3">
        <div className="w-9 h-9 rounded-lg bg-indigo-600 flex items-center justify-center text-white font-bold text-lg shadow-lg shadow-indigo-500/30">
          D
        </div>
        <div>
          <h1 className="font-bold text-white tracking-wide text-base">DARAM ADMIN</h1>
          <p className="text-xs text-indigo-400 font-mono font-medium">{currentUser.groupName || currentUser.role}</p>
        </div>
      </div>

      <nav className="flex-1 px-3 py-4 space-y-1 overflow-y-auto">
        <div className="px-3 pb-2 text-[10px] font-bold uppercase tracking-wider text-slate-400">
          접근 허용 메뉴 (RBAC)
        </div>
        {visibleNavItems.map((item) => {
          const active = currentTab === item.id;
          return (
            <button
              key={item.id}
              onClick={() => onSelectTab(item.id)}
              className={`w-full flex items-center gap-3 px-3 py-2.5 rounded-lg text-xs font-medium transition-all ${
                active
                  ? 'bg-indigo-600 text-white font-semibold shadow-md shadow-indigo-600/20'
                  : 'text-slate-400 hover:text-white hover:bg-slate-800/60'
              }`}
            >
              <span className={active ? 'text-white' : 'text-slate-400'}>{item.icon}</span>
              <span>{item.label}</span>
            </button>
          );
        })}
      </nav>

      {/* User Info & Logout Footer */}
      <div className="p-3 border-t border-slate-800 bg-slate-950/60">
        <div className="p-2.5 rounded-xl bg-slate-900 border border-slate-800">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <div className="w-7 h-7 rounded-full bg-indigo-600/30 border border-indigo-500/40 text-indigo-400 flex items-center justify-center text-xs font-bold font-mono">
                {currentUser.username[0]?.toUpperCase()}
              </div>
              <div>
                <p className="text-xs font-bold text-white font-mono">{currentUser.username}</p>
                <p className="text-[10px] text-slate-400">{currentUser.role}</p>
              </div>
            </div>
            <button
              onClick={onLogout}
              title="로그아웃"
              className="p-1.5 text-slate-400 hover:text-rose-400 hover:bg-slate-800 rounded-lg transition-colors"
            >
              <LogOut size={16} />
            </button>
          </div>
          <div className="mt-2 pt-2 border-t border-slate-800/80 flex items-center justify-between text-[10px] text-slate-400">
            <span className="flex items-center gap-1">
              <ShieldCheck size={11} className="text-emerald-400" />
              세션 유휴 15분
            </span>
            <span className="text-slate-400 font-mono">HttpOnly 쿠키</span>
          </div>
        </div>
      </div>
    </aside>
  );
};
