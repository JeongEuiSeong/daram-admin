import React from 'react';
import { LogOut, PanelLeftClose, PanelLeftOpen } from 'lucide-react';
import { AuthSessionUser } from '../types';
import { NAV_ITEMS, NavTab } from '../navigation';

export const ROLE_LABELS: Record<AuthSessionUser['role'], string> = {
  SUPER_ADMIN: '최고관리자',
  PLATFORM_ADMIN: '플랫폼 관리자',
  PROJECT_ADMIN: '프로젝트 관리자',
  OPERATOR: '운영자',
  APPROVER: '승인자',
  VIEWER: '조회자',
};

interface SidebarProps {
  currentTab: NavTab;
  onSelectTab: (tab: NavTab) => void;
  currentUser: AuthSessionUser;
  onLogout: () => void;
  /** 사용자 영역을 누르면 "내 정보" 팝업을 연다 */
  onOpenMyAccount: () => void;
  collapsed: boolean;
  onToggleCollapsed: () => void;
}

export const Sidebar: React.FC<SidebarProps> = ({
  currentTab,
  onSelectTab,
  currentUser,
  onLogout,
  onOpenMyAccount,
  collapsed,
  onToggleCollapsed,
}) => {
  // RBAC: 사용자의 allowedMenus에 포함된 메뉴만 필터링 (최고 관리자는 전체 허용)
  const allowedCodeSet = new Set(currentUser.allowedMenus?.map((m) => m.menuCode) || []);
  const visibleNavItems = currentUser.role === 'SUPER_ADMIN'
    ? NAV_ITEMS
    : NAV_ITEMS.filter((item) => allowedCodeSet.has(item.menuCode));

  const roleLabel = ROLE_LABELS[currentUser.role] ?? currentUser.role;
  const toggleLabel = collapsed ? '메뉴 펼치기' : '메뉴 접기';
  const ToggleIcon = collapsed ? PanelLeftOpen : PanelLeftClose;

  return (
    <aside
      className={`${collapsed ? 'w-16' : 'w-64'} bg-slate-900 text-slate-300 flex flex-col shrink-0 border-r border-slate-800 transition-[width] duration-200`}
    >
      <div
        className={`border-b border-slate-800 flex items-center ${
          collapsed ? 'flex-col gap-2 py-3' : 'p-5 gap-3'
        }`}
      >
        <div className="w-9 h-9 shrink-0 rounded-lg bg-indigo-600 flex items-center justify-center text-white font-bold text-lg shadow-lg shadow-indigo-500/30">
          D
        </div>
        {!collapsed && (
          <div className="flex-1 min-w-0">
            <h1 className="font-bold text-white tracking-wide text-base">다람 관리 콘솔</h1>
            <p className="text-xs text-indigo-400 font-medium truncate">{currentUser.groupName || roleLabel}</p>
          </div>
        )}
        <button
          onClick={onToggleCollapsed}
          title={toggleLabel}
          aria-label={toggleLabel}
          aria-expanded={!collapsed}
          className="p-1.5 text-slate-400 hover:text-white hover:bg-slate-800 rounded-lg transition-colors"
        >
          <ToggleIcon size={18} />
        </button>
      </div>

      <nav className={`flex-1 py-4 space-y-1 overflow-y-auto ${collapsed ? 'px-2' : 'px-3'}`}>
        {visibleNavItems.map((item) => {
          const active = currentTab === item.id;
          const Icon = item.icon;
          return (
            <button
              key={item.id}
              onClick={() => onSelectTab(item.id)}
              title={item.label}
              aria-label={item.label}
              aria-current={active ? 'page' : undefined}
              className={`w-full flex items-center rounded-lg text-sm font-medium transition-all ${
                collapsed ? 'justify-center py-2.5' : 'gap-3 px-3 py-2.5'
              } ${
                active
                  ? 'bg-indigo-600 text-white font-semibold shadow-md shadow-indigo-600/20'
                  : 'text-slate-400 hover:text-white hover:bg-slate-800/60'
              }`}
            >
              <Icon size={18} className={`shrink-0 ${active ? 'text-white' : 'text-slate-400'}`} />
              {!collapsed && <span>{item.label}</span>}
            </button>
          );
        })}
      </nav>

      {/* User Info & Logout Footer */}
      <div className="p-3 border-t border-slate-800 bg-slate-950/60">
        {collapsed ? (
          <div className="flex flex-col items-center gap-2">
            <button
              type="button"
              onClick={onOpenMyAccount}
              title={`내 정보 · ${currentUser.username} · ${roleLabel}`}
              aria-label="내 정보"
              className="w-8 h-8 rounded-full bg-indigo-600/30 border border-indigo-500/40 text-indigo-400 flex items-center justify-center text-xs font-bold font-mono hover:bg-indigo-600/50 focus-visible:ring-2 ring-indigo-400"
            >
              {currentUser.username[0]?.toUpperCase()}
            </button>
            <button
              onClick={onLogout}
              title="로그아웃"
              aria-label="로그아웃"
              className="p-1.5 text-slate-400 hover:text-rose-400 hover:bg-slate-800 rounded-lg transition-colors"
            >
              <LogOut size={16} />
            </button>
          </div>
        ) : (
          <div className="p-2.5 rounded-xl bg-slate-900 border border-slate-800">
            <div className="flex items-center justify-between">
              <button
                type="button"
                onClick={onOpenMyAccount}
                title="내 정보"
                className="flex items-center gap-2 min-w-0 text-left rounded-lg -m-1 p-1 hover:bg-slate-800 focus-visible:ring-2 ring-indigo-400"
              >
                <div className="w-7 h-7 shrink-0 rounded-full bg-indigo-600/30 border border-indigo-500/40 text-indigo-400 flex items-center justify-center text-xs font-bold font-mono">
                  {currentUser.username[0]?.toUpperCase()}
                </div>
                <div className="min-w-0">
                  <p className="text-xs font-bold text-white font-mono truncate">{currentUser.username}</p>
                  <p className="text-[11px] text-slate-400">{roleLabel} · 내 정보</p>
                </div>
              </button>
              <button
                onClick={onLogout}
                title="로그아웃"
                aria-label="로그아웃"
                className="p-1.5 text-slate-400 hover:text-rose-400 hover:bg-slate-800 rounded-lg transition-colors"
              >
                <LogOut size={16} />
              </button>
            </div>
          </div>
        )}
      </div>
    </aside>
  );
};
