import React, { useEffect, useState } from 'react';
import { AuthSessionUser, EnvironmentType, Project } from './types';
import { fetchProjects, fetchSession, fetchSessionResult, logout, logPageAccess, SESSION_ENDED_EVENT } from './api/client';
import { Sidebar } from './components/Sidebar';
import { NAV_ITEMS, NavTab, SIDEBAR_COLLAPSED_KEY, initialSidebarCollapsed } from './navigation';
import { Header } from './components/Header';
import { LoginPage } from './pages/LoginPage';
import { SessionTimeoutModal } from './components/SessionTimeoutModal';
import { MyAccountModal } from './components/MyAccountModal';
import { PasswordChangeForm } from './components/PasswordChangeForm';
import { DashboardPage } from './pages/DashboardPage';
import { ApiConfigPage } from './pages/ApiConfigPage';
import { DraftPublishPage } from './pages/DraftPublishPage';
import { SnapshotsPage } from './pages/SnapshotsPage';
import { FeatureFlagsPage } from './pages/FeatureFlagsPage';
import { SystemPoliciesPage } from './pages/SystemPoliciesPage';
import { SecretsPage } from './pages/SecretsPage';
import { MonitoringPage } from './pages/MonitoringPage';
import { TestConsolePage } from './pages/TestConsolePage';
import { AuditLogsPage } from './pages/AuditLogsPage';
import { UserManagementPage } from './pages/UserManagementPage';
import { BatchManagementPage } from './pages/BatchManagementPage';
import { ProjectManagementPage } from './pages/ProjectManagementPage';
import { useProjectRole } from './hooks/useProjectRole';
import { ShieldAlert, FolderX } from 'lucide-react';
import { Button } from './components/Button';

const MENU_CODE_MAP = Object.fromEntries(NAV_ITEMS.map((item) => [item.id, item.menuCode])) as Record<NavTab, string>;

export const App: React.FC = () => {
  const [currentUser, setCurrentUser] = useState<AuthSessionUser | null>(null);
  const [showMyAccount, setShowMyAccount] = useState(false);
  const [loginNotice, setLoginNotice] = useState<string | null>(null);
  const [checkingAuth, setCheckingAuth] = useState(true);

  const [projects, setProjects] = useState<Project[]>([]);
  const [projectsLoaded, setProjectsLoaded] = useState(false);
  const [projectsError, setProjectsError] = useState(false);
  const [selectedProject, setSelectedProject] = useState<string>('');
  const [selectedEnv, setSelectedEnv] = useState<EnvironmentType>('DEV');
  const [currentTab, setCurrentTab] = useState<NavTab>('dashboard');
  const [sidebarCollapsed, setSidebarCollapsed] = useState<boolean>(() => {
    let stored: string | null = null;
    try {
      stored = localStorage.getItem(SIDEBAR_COLLAPSED_KEY);
    } catch {
      stored = null;
    }
    return initialSidebarCollapsed(stored, window.innerWidth);
  });

  const toggleSidebarCollapsed = () => {
    const next = !sidebarCollapsed;
    setSidebarCollapsed(next);
    try {
      localStorage.setItem(SIDEBAR_COLLAPSED_KEY, String(next));
    } catch {
      // 저장 실패는 무시 (이번 접속에서만 적용)
    }
  };

  // 비밀번호 변경·OTP 재발급 중 계정이 잠기거나(423) 세션이 끊기면(401) 로그인 화면으로 돌아간다
  useEffect(() => {
    const onSessionEnded = (e: Event) => {
      setShowMyAccount(false);
      setLoginNotice((e as CustomEvent<string>).detail);
      setCurrentUser(null);
    };
    window.addEventListener(SESSION_ENDED_EVENT, onSessionEnded);
    return () => window.removeEventListener(SESSION_ENDED_EVENT, onSessionEnded);
  }, []);

  // 세션 복원 및 확인
  useEffect(() => {
    fetchSession()
      .then((user) => {
        if (user) {
          setCurrentUser(user);
        }
      })
      .finally(() => setCheckingAuth(false));
  }, []);

  // 프로젝트 목록 로드 (보관된 프로젝트는 선택 대상에서 제외, 선택값이 사라지면 첫 항목으로)
  const loadProjects = () => {
    setProjectsError(false);
    return fetchProjects()
      .then((data) => {
        const active = (data || []).filter((p) => p.status !== 'ARCHIVED');
        setProjects(active);
        setSelectedProject((prev) =>
          active.some((p) => p.projectKey === prev) ? prev : active[0]?.projectKey ?? ''
        );
      })
      .catch((e) => {
        console.error('Failed to fetch projects', e);
        setProjectsError(true);
      })
      .finally(() => setProjectsLoaded(true));
  };

  useEffect(() => {
    if (currentUser && !currentUser.mustChangePassword) {
      loadProjects();
    } else {
      setProjects([]);
      setProjectsLoaded(false);
      setProjectsError(false);
      setSelectedProject('');
    }
  }, [currentUser?.userId, currentUser?.mustChangePassword]);

  // 세션 재조회: 명시적 401만 로그아웃, 일시적 오류(네트워크/5xx)는 현재 상태 유지
  const refreshSession = () =>
    fetchSessionResult().then((r) => {
      if (r.status === 'ok') {
        setCurrentUser(r.user);
        loadProjects();
      } else if (r.status === 'unauthorized') {
        setCurrentUser(null);
      }
    });

  // 화면 전환 시 금융권 화면 접근 감사로그(Page Access Log) 자동 전송 + 세션(프로젝트 역할/메뉴) 재조회
  const handleSelectTab = (tab: NavTab) => {
    setCurrentTab(tab);
    logPageAccess(MENU_CODE_MAP[tab] || 'UNKNOWN', `/${tab}`);
    refreshSession();
  };

  const { role: projectRole, canWrite: projectCanWrite } = useProjectRole(currentUser, selectedProject);

  const handleLogout = async () => {
    await logout();
    setCurrentUser(null);
  };

  if (checkingAuth) {
    return (
      <div className="min-h-screen bg-slate-900 flex items-center justify-center text-white text-xs font-mono">
        보안 세션 확인 중...
      </div>
    );
  }

  // 비로그인 상태 -> 금융권 2FA 로그인 화면 렌더링
  if (!currentUser) {
    return <LoginPage notice={loginNotice} onLoginSuccess={(user) => {
      setLoginNotice(null);
      setCurrentUser(user);
      if (!user.mustChangePassword) {
        handleSelectTab('dashboard');
      }
    }} />;
  }

  // 임시 비밀번호로 로그인: 비밀번호를 바꾸기 전에는 다른 화면을 쓸 수 없다
  if (currentUser.mustChangePassword) {
    return (
      <div className="min-h-screen bg-slate-900 flex items-center justify-center p-4">
        <div className="w-full max-w-md bg-white rounded-2xl shadow-xl p-6 space-y-4">
          <div>
            <h1 className="font-bold text-slate-900">비밀번호를 변경하세요</h1>
            <p className="text-xs text-slate-500 mt-1">
              관리자가 발급한 임시 비밀번호로 로그인했습니다. 새 비밀번호로 바꿔야 관리 콘솔을 쓸 수 있습니다.
            </p>
          </div>
          <PasswordChangeForm onDone={() => {
            fetchSessionResult().then((r) => {
              if (r.status === 'ok') {
                setCurrentUser(r.user);
                setCurrentTab('dashboard');
              } else if (r.status === 'unauthorized') {
                setCurrentUser(null);
              }
            });
          }} />
          <button onClick={handleLogout} className="w-full text-xs text-slate-500 hover:text-rose-600">로그아웃</button>
        </div>
      </div>
    );
  }

  // RBAC 화면 권한 검증: 사용자의 허용 메뉴 목록에 현재 탭이 포함되어 있는지 확인
  const targetCode = MENU_CODE_MAP[currentTab];
  const isAllowed = currentUser.role === 'SUPER_ADMIN' ||
    currentUser.allowedMenus?.some((m) => m.menuCode === targetCode);

  const renderContent = () => {
    if (!isAllowed) {
      return (
        <div className="h-96 flex flex-col items-center justify-center text-center p-6 bg-white rounded-2xl border border-rose-200 shadow-sm">
          <div className="w-16 h-16 bg-rose-50 text-rose-600 rounded-full flex items-center justify-center mb-3">
            <ShieldAlert size={36} />
          </div>
          <h3 className="text-lg font-bold text-slate-900">이 화면을 볼 권한이 없습니다</h3>
          <p className="text-xs text-slate-500 mt-1 max-w-sm">
            현재 계정에는 이 화면을 볼 수 있는 권한이 없습니다. 프로젝트 운영자 또는 최고관리자에게 권한을 요청하세요.
          </p>
          <Button variant="primary" className="mt-5" onClick={() => handleSelectTab('dashboard')}>
            현황 화면으로 돌아가기
          </Button>
        </div>
      );
    }

    const isSuperAdmin = currentUser.role === 'SUPER_ADMIN';

    // 프로젝트 선택이 필요 없는 화면 (프로젝트 0개여도 접근 가능)
    const projectAgnostic = currentTab === 'project-management' || currentTab === 'user-management' || currentTab === 'audit-logs';
    if (projectsLoaded && projectsError && projects.length === 0 && !projectAgnostic) {
      return (
        <div className="h-96 flex flex-col items-center justify-center text-center p-6 bg-white rounded-2xl border border-slate-200 shadow-sm">
          <div className="w-16 h-16 bg-rose-50 text-rose-500 rounded-full flex items-center justify-center mb-3">
            <FolderX size={36} />
          </div>
          <h3 className="text-lg font-bold text-slate-900">프로젝트 목록을 불러오지 못했습니다</h3>
          <p className="text-xs text-slate-500 mt-1 max-w-sm">
            네트워크나 서버에 문제가 있을 수 있습니다. 잠시 후 다시 시도해 주세요.
          </p>
          <Button variant="primary" className="mt-5" onClick={() => { setProjectsLoaded(false); loadProjects(); }}>
            다시 시도
          </Button>
        </div>
      );
    }
    if (projectsLoaded && !projectsError && projects.length === 0 && !projectAgnostic) {
      return (
        <div className="h-96 flex flex-col items-center justify-center text-center p-6 bg-white rounded-2xl border border-slate-200 shadow-sm">
          <div className="w-16 h-16 bg-slate-100 text-slate-500 rounded-full flex items-center justify-center mb-3">
            <FolderX size={36} />
          </div>
          <h3 className="text-lg font-bold text-slate-900">배정된 프로젝트가 없습니다</h3>
          <p className="text-xs text-slate-500 mt-1 max-w-sm">
            프로젝트 운영자 또는 최고관리자에게 프로젝트 접근 권한을 요청하세요.
          </p>
        </div>
      );
    }
    if (!projectsLoaded && !projectAgnostic) {
      return <div className="p-6 text-xs text-slate-500">프로젝트 목록을 불러오는 중...</div>;
    }

    // 쓰기 권한 = 선택 프로젝트에서의 역할(OPERATOR/SUPER_ADMIN) 이면서 메뉴 쓰기 권한 보유
    const canWriteMenu = (menuCode: string): boolean => {
      if (!projectCanWrite) return false;
      if (isSuperAdmin) return true;
      const menu = currentUser.allowedMenus?.find((m) => m.menuCode === menuCode);
      return menu ? Boolean(menu.canWrite) : false;
    };

    switch (currentTab) {
      case 'dashboard':
        return <DashboardPage projectKey={selectedProject} envType={selectedEnv} />;
      case 'api-config':
        return (
          <ApiConfigPage
            projectKey={selectedProject}
            envType={selectedEnv}
            canWrite={canWriteMenu('SYSTEM_API')}
          />
        );
      case 'draft-publish':
        return (
          <DraftPublishPage
            projectKey={selectedProject}
            envType={selectedEnv}
            currentUsername={currentUser.username}
            canWrite={canWriteMenu('DRAFT_PUBLISH')}
          />
        );
      case 'snapshots':
        return (
          <SnapshotsPage
            projectKey={selectedProject}
            envType={selectedEnv}
            canWrite={canWriteMenu('SNAPSHOTS')}
          />
        );
      case 'feature-flags':
        return (
          <FeatureFlagsPage
            projectKey={selectedProject}
            envType={selectedEnv}
            canWrite={canWriteMenu('FEATURE_FLAGS')}
          />
        );
      case 'system-policies':
        return (
          <SystemPoliciesPage
            projectKey={selectedProject}
            envType={selectedEnv}
            canWrite={canWriteMenu('SYSTEM_POLICIES')}
          />
        );
      case 'secrets':
        return (
          <SecretsPage
            projectKey={selectedProject}
            envType={selectedEnv}
            canWrite={canWriteMenu('SECRETS')}
          />
        );
      case 'batches':
        return (
          <BatchManagementPage
            projectKey={selectedProject}
            envType={selectedEnv}
            canWrite={canWriteMenu('BATCH_GOVERNANCE')}
          />
        );
      case 'monitoring':
        return <MonitoringPage projectKey={selectedProject} envType={selectedEnv} />;
      case 'test-console':
        return <TestConsolePage />;
      case 'audit-logs':
        return <AuditLogsPage />;
      case 'user-management':
        return (
          <UserManagementPage currentUser={currentUser} projects={projects} />
        );
      case 'project-management':
        return <ProjectManagementPage onChanged={loadProjects} onSessionLost={() => setCurrentUser(null)} />;
      default:
        return <DashboardPage projectKey={selectedProject} envType={selectedEnv} />;
    }
  };

  return (
    <div className="flex h-screen bg-slate-50 font-sans text-slate-900 overflow-hidden">
      <Sidebar
        currentTab={currentTab}
        onSelectTab={handleSelectTab}
        currentUser={currentUser}
        onLogout={handleLogout}
        onOpenMyAccount={() => setShowMyAccount(true)}
        collapsed={sidebarCollapsed}
        onToggleCollapsed={toggleSidebarCollapsed}
      />

      <div className="flex-1 flex flex-col min-w-0 overflow-hidden">
        <Header
          projects={projects}
          selectedProject={selectedProject}
          onSelectProject={setSelectedProject}
          selectedEnv={selectedEnv}
          onSelectEnv={setSelectedEnv}
          role={projectRole}
        />

        <main className="flex-1 overflow-y-auto p-6 md:p-8">
          <div className="max-w-7xl mx-auto">{renderContent()}</div>
        </main>
      </div>

      {showMyAccount && (
        <MyAccountModal
          onClose={() => setShowMyAccount(false)}
          onPasswordChanged={refreshSession}
        />
      )}

      {/* 15분 세션 유휴 타임아웃 경고 및 자동 로그아웃 모달 */}
      <SessionTimeoutModal
        onExtendSession={() =>
          fetchSessionResult().then((r) => {
            if (r.status === 'ok') setCurrentUser(r.user);
            else if (r.status === 'unauthorized') setCurrentUser(null);
          })
        }
        onLogout={handleLogout}
      />
    </div>
  );
};
