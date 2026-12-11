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
  Clock,
  FolderKanban,
  type LucideIcon,
} from 'lucide-react';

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

export interface NavItem {
  id: NavTab;
  menuCode: string;
  label: string;
  icon: LucideIcon;
}

export const NAV_ITEMS: NavItem[] = [
  { id: 'dashboard', menuCode: 'DASHBOARD', label: '현황', icon: LayoutDashboard },
  { id: 'api-config', menuCode: 'SYSTEM_API', label: '외부 연동', icon: Layers },
  { id: 'draft-publish', menuCode: 'DRAFT_PUBLISH', label: '설정 변경·배포', icon: FileEdit },
  { id: 'snapshots', menuCode: 'SNAPSHOTS', label: '배포 이력·되돌리기', icon: History },
  { id: 'feature-flags', menuCode: 'FEATURE_FLAGS', label: '기능 켜기/끄기', icon: Flag },
  { id: 'system-policies', menuCode: 'SYSTEM_POLICIES', label: '운영 설정값', icon: Sliders },
  { id: 'secrets', menuCode: 'SECRETS', label: '보안 키', icon: KeyRound },
  { id: 'batches', menuCode: 'BATCH_GOVERNANCE', label: '정기 작업', icon: Clock },
  { id: 'monitoring', menuCode: 'MONITORING', label: '호출 기록', icon: Activity },
  { id: 'test-console', menuCode: 'TEST_CONSOLE', label: '연동 테스트', icon: Terminal },
  { id: 'audit-logs', menuCode: 'AUDIT_LOGS', label: '작업 기록', icon: ShieldAlert },
  { id: 'user-management', menuCode: 'USER_MANAGEMENT', label: '사용자·권한', icon: Users },
  { id: 'project-management', menuCode: 'PROJECT_MANAGEMENT', label: '프로젝트 관리', icon: FolderKanban },
];

export function navLabel(id: NavTab): string {
  return NAV_ITEMS.find((item) => item.id === id)?.label ?? id;
}

export const SIDEBAR_COLLAPSED_KEY = 'daram.sidebar.collapsed';

export function initialSidebarCollapsed(stored: string | null, viewportWidth: number): boolean {
  if (stored === 'true') return true;
  if (stored === 'false') return false;
  return viewportWidth < 1024;
}
