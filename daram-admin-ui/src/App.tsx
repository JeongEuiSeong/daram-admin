import React, { useEffect, useState } from 'react';
import { AuthSessionUser, EnvironmentType, Project } from './types';
import { fetchProjects, fetchSession, logout, logPageAccess } from './api/client';
import { NavTab, Sidebar } from './components/Sidebar';
import { Header } from './components/Header';
import { LoginPage } from './pages/LoginPage';
import { SessionTimeoutModal } from './components/SessionTimeoutModal';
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
import { ShieldAlert } from 'lucide-react';

export const App: React.FC = () => {
  const [currentUser, setCurrentUser] = useState<AuthSessionUser | null>(null);
  const [checkingAuth, setCheckingAuth] = useState(true);

  const [projects, setProjects] = useState<Project[]>([
    { id: 1, projectKey: 'sample-service', name: 'Sample Billing & Charging Service', createdAt: '' }
  ]);
  const [selectedProject, setSelectedProject] = useState<string>('sample-service');
  const [selectedEnv, setSelectedEnv] = useState<EnvironmentType>('DEV');
  const [currentTab, setCurrentTab] = useState<NavTab>('dashboard');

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

  // 프로젝트 목록 로드
  useEffect(() => {
    if (currentUser) {
      fetchProjects()
        .then((data) => {
          if (data && data.length > 0) {
            setProjects(data);
            if (!selectedProject) setSelectedProject(data[0].projectKey);
          }
        })
        .catch(() => {});
    }
  }, [currentUser]);

  // 화면 전환 시 금융권 화면 접근 감사로그(Page Access Log) 자동 전송
  const handleSelectTab = (tab: NavTab) => {
    setCurrentTab(tab);
    const menuCodeMap: Record<NavTab, string> = {
      'dashboard': 'DASHBOARD',
      'api-config': 'SYSTEM_API',
      'draft-publish': 'DRAFT_PUBLISH',
      'snapshots': 'SNAPSHOTS',
      'feature-flags': 'FEATURE_FLAGS',
      'system-policies': 'SYSTEM_POLICIES',
      'secrets': 'SECRETS',
      'monitoring': 'MONITORING',
      'test-console': 'TEST_CONSOLE',
      'audit-logs': 'AUDIT_LOGS',
      'user-management': 'USER_MANAGEMENT',
    };
    logPageAccess(menuCodeMap[tab] || 'UNKNOWN', `/${tab}`);
  };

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
    return <LoginPage onLoginSuccess={(user) => {
      setCurrentUser(user);
      handleSelectTab('dashboard');
    }} />;
  }

  // RBAC 화면 권한 검증: 사용자의 허용 메뉴 목록에 현재 탭이 포함되어 있는지 확인
  const menuCodeMap: Record<NavTab, string> = {
    'dashboard': 'DASHBOARD',
    'api-config': 'SYSTEM_API',
    'draft-publish': 'DRAFT_PUBLISH',
    'snapshots': 'SNAPSHOTS',
    'feature-flags': 'FEATURE_FLAGS',
    'system-policies': 'SYSTEM_POLICIES',
    'secrets': 'SECRETS',
    'monitoring': 'MONITORING',
    'test-console': 'TEST_CONSOLE',
    'audit-logs': 'AUDIT_LOGS',
    'user-management': 'USER_MANAGEMENT',
  };

  const targetCode = menuCodeMap[currentTab];
  const isAllowed = currentUser.role === 'SUPER_ADMIN' ||
    currentUser.allowedMenus?.some((m) => m.menuCode === targetCode);

  const renderContent = () => {
    if (!isAllowed) {
      return (
        <div className="h-96 flex flex-col items-center justify-center text-center p-6 bg-white rounded-2xl border border-rose-200 shadow-sm">
          <div className="w-16 h-16 bg-rose-50 text-rose-600 rounded-full flex items-center justify-center mb-3">
            <ShieldAlert size={36} />
          </div>
          <h3 className="text-lg font-bold text-slate-900">접근 권한이 없습니다 (403 Forbidden)</h3>
          <p className="text-xs text-slate-500 mt-1 max-w-sm">
            소속 권한 그룹(<span className="font-bold text-indigo-600">{currentUser.groupName}</span>)에
            이 화면에 대한 인가가 부여되지 않았습니다. 최고 관리자에게 권한을 요청하세요.
          </p>
          <button
            onClick={() => handleSelectTab('dashboard')}
            className="mt-5 px-4 py-2 bg-indigo-600 hover:bg-indigo-700 text-white rounded-xl text-xs font-bold shadow-sm"
          >
            대시보드로 돌아가기
          </button>
        </div>
      );
    }

    const isSuperAdmin = currentUser.role === 'SUPER_ADMIN';
    const canWriteMenu = (menuCode: string): boolean => {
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
            operator={currentUser.username}
          />
        );
      case 'draft-publish':
        return (
          <DraftPublishPage
            projectKey={selectedProject}
            envType={selectedEnv}
            operator={currentUser.username}
            canWrite={canWriteMenu('DRAFT_PUBLISH')}
          />
        );
      case 'snapshots':
        return (
          <SnapshotsPage
            projectKey={selectedProject}
            envType={selectedEnv}
            operator={currentUser.username}
            canWrite={canWriteMenu('SNAPSHOTS')}
          />
        );
      case 'feature-flags':
        return (
          <FeatureFlagsPage
            projectKey={selectedProject}
            envType={selectedEnv}
            canWrite={canWriteMenu('FEATURE_FLAGS')}
            operator={currentUser.username}
          />
        );
      case 'system-policies':
        return (
          <SystemPoliciesPage
            projectKey={selectedProject}
            envType={selectedEnv}
            canWrite={canWriteMenu('SYSTEM_POLICIES')}
            operator={currentUser.username}
          />
        );
      case 'secrets':
        return (
          <SecretsPage
            projectKey={selectedProject}
            envType={selectedEnv}
            canWrite={canWriteMenu('SECRETS')}
            operator={currentUser.username}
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
          <UserManagementPage
            currentUsername={currentUser.username}
            canWrite={currentUser.role === 'SUPER_ADMIN' || canWriteMenu('USER_MANAGEMENT')}
          />
        );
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
      />

      <div className="flex-1 flex flex-col min-w-0 overflow-hidden">
        <Header
          projects={projects}
          selectedProject={selectedProject}
          onSelectProject={setSelectedProject}
          selectedEnv={selectedEnv}
          onSelectEnv={setSelectedEnv}
        />

        <main className="flex-1 overflow-y-auto p-6 md:p-8">
          <div className="max-w-7xl mx-auto">{renderContent()}</div>
        </main>
      </div>

      {/* 15분 세션 유휴 타임아웃 경고 및 자동 로그아웃 모달 */}
      <SessionTimeoutModal
        onExtendSession={() => fetchSession().then(setCurrentUser)}
        onLogout={handleLogout}
      />
    </div>
  );
};
