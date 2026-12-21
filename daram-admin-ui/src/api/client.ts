import {
  ConfigurationSnapshot,
  DraftEntity,
  EnvironmentType,
  MonitoringSummary,
  Project,
  SecretItem,
  SnapshotEntity,
  ApiCallRecord,
  AuditLog,
  SdkClientList,
  SdkClientMemberView,
  SdkIssuedKey,
  PolicyUsageResponse
} from '../types';

const API_BASE = '/api/v1';

/** 실패(네트워크/비정상 응답)는 빈 목록과 구분되도록 예외를 던진다. */
export async function fetchProjects(): Promise<Project[]> {
  const res = await fetch(`${API_BASE}/projects`);
  if (!res.ok) throw new Error(`프로젝트 목록 조회 실패 (${res.status})`);
  const data = await res.json();
  return Array.isArray(data) ? data : [];
}

export async function fetchDraft(projectKey: string, envType: EnvironmentType): Promise<DraftEntity | null> {
  try {
    const res = await fetch(`${API_BASE}/configs/${projectKey}/${envType}/draft`);
    if (!res.ok) return null;
    return await res.json();
  } catch (e) {
    console.error('Failed to fetch draft', e);
    return null;
  }
}

export async function saveDraft(
  projectKey: string,
  envType: EnvironmentType,
  snapshot: ConfigurationSnapshot): Promise<DraftEntity> {
  const res = await fetch(`${API_BASE}/configs/${projectKey}/${envType}/draft`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(snapshot),
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: 'Save failed' }));
    throw new Error(err.message || 'Save failed');
  }
  return res.json();
}

export async function validateDraft(projectKey: string, envType: EnvironmentType) {
  const res = await fetch(`${API_BASE}/configs/${projectKey}/${envType}/validate`, {
    method: 'POST',
  });
  if (!res.ok) {
    return { valid: false, errors: ['서버 검증 요청 실패 (HTTP ' + res.status + ')'] };
  }
  return res.json();
}

export async function requestApproval(projectKey: string, envType: EnvironmentType) {
  const res = await fetch(`${API_BASE}/configs/${projectKey}/${envType}/request-approval`, {
    method: 'POST',
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: 'Request approval failed' }));
    throw new Error(err.message || 'Request approval failed');
  }
  return res.json();
}

export async function approveDraft(projectKey: string, envType: EnvironmentType) {
  const res = await fetch(`${API_BASE}/configs/${projectKey}/${envType}/approve`, {
    method: 'POST',
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: 'Approval failed' }));
    throw new Error(err.message || 'Approval failed');
  }
  return res.json();
}

export async function rejectDraft(projectKey: string, envType: EnvironmentType, reason: string) {
  const res = await fetch(`${API_BASE}/configs/${projectKey}/${envType}/reject`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ reason }),
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({}));
    throw new Error(err.message || '반려 처리에 실패했습니다.');
  }
  return res.json();
}

/** 최신 배포 스냅샷 (배포 이력이 없으면 null) — Draft 변경 요약의 비교 기준 */
export async function fetchLatestSnapshot(projectKey: string, envType: EnvironmentType): Promise<SnapshotEntity | null> {
  const res = await fetch(`${API_BASE}/configs/${projectKey}/${envType}/snapshots/latest`);
  if (res.status === 404) return null;
  if (!res.ok) throw new Error('최신 배포 스냅샷을 불러오지 못했습니다.');
  return res.json();
}

export async function publishSnapshot(projectKey: string, envType: EnvironmentType): Promise<SnapshotEntity> {
  const res = await fetch(`${API_BASE}/configs/${projectKey}/${envType}/publish`, {
    method: 'POST',
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: 'Publish failed' }));
    throw new Error(err.message || 'Publish failed');
  }
  return res.json();
}

export async function rollbackSnapshot(projectKey: string, envType: EnvironmentType, targetVersion: number): Promise<SnapshotEntity> {
  const res = await fetch(`${API_BASE}/configs/${projectKey}/${envType}/rollback/${targetVersion}`, {
    method: 'POST',
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: 'Rollback failed' }));
    throw new Error(err.message || 'Rollback failed');
  }
  return res.json();
}

export async function fetchSnapshots(projectKey: string, envType: EnvironmentType): Promise<SnapshotEntity[]> {
  try {
    const res = await fetch(`${API_BASE}/configs/${projectKey}/${envType}/snapshots`);
    if (!res.ok) return [];
    const data = await res.json();
    return Array.isArray(data) ? data : [];
  } catch (e) {
    console.error('Failed to fetch snapshots', e);
    return [];
  }
}

export async function fetchSecrets(projectKey: string, envType: EnvironmentType): Promise<SecretItem[]> {
  try {
    const res = await fetch(`${API_BASE}/secrets/${projectKey}/${envType}`);
    if (!res.ok) return [];
    const data = await res.json();
    return Array.isArray(data) ? data : [];
  } catch (e) {
    console.error('Failed to fetch secrets', e);
    return [];
  }
}

export async function createSecret(projectKey: string, envType: EnvironmentType, secretKey: string, plainValue: string): Promise<SecretItem> {
  const res = await fetch(`${API_BASE}/secrets/${projectKey}/${envType}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ secretKey, plainValue }),
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: 'Create secret failed' }));
    throw new Error(err.message || 'Create secret failed');
  }
  return res.json();
}

export async function deleteSecret(projectKey: string, envType: EnvironmentType, refId: string): Promise<void> {
  const res = await fetch(`${API_BASE}/secrets/${projectKey}/${envType}/${refId}`, {
    method: 'DELETE',
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: 'Delete secret failed' }));
    throw new Error(err.message || 'Delete secret failed');
  }
}

export async function fetchMonitoringSummary(projectKey: string, envType: EnvironmentType): Promise<MonitoringSummary> {
  try {
    const res = await fetch(`${API_BASE}/monitoring/summary?projectKey=${projectKey}&envType=${envType}`);
    if (!res.ok) return { totalCalls: 0, successCalls: 0, failureCalls: 0, successRate: 100 };
    return await res.json();
  } catch (e) {
    return { totalCalls: 0, successCalls: 0, failureCalls: 0, successRate: 100 };
  }
}

export async function fetchCallRecords(projectKey: string, envType: EnvironmentType): Promise<ApiCallRecord[]> {
  try {
    const res = await fetch(`${API_BASE}/monitoring/records?projectKey=${projectKey}&envType=${envType}&page=0&size=30`);
    if (!res.ok) return [];
    const data = await res.json();
    return Array.isArray(data?.content) ? data.content : [];
  } catch (e) {
    console.error('Failed to fetch call records', e);
    return [];
  }
}

export async function fetchPayload(recordId: number) {
  try {
    const res = await fetch(`${API_BASE}/monitoring/records/${recordId}/payload`);
    if (!res.ok) return null;
    return await res.json();
  } catch (e) {
    return null;
  }
}

export async function fetchAuditLogs(): Promise<AuditLog[]> {
  try {
    const res = await fetch(`${API_BASE}/audit-logs/recent`);
    if (!res.ok) return [];
    const data = await res.json();
    return Array.isArray(data) ? data : [];
  } catch (e) {
    console.error('Failed to fetch audit logs', e);
    return [];
  }
}

export async function executeAgentTest(targetUrl: string, httpMethod: string, headers?: Record<string, string>, body?: string) {
  const res = await fetch('/api/v1/agent/execute', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ targetUrl, httpMethod, headers, requestBody: body }),
  });
  return res.json();
}

import {
  AuthSessionUser,
  UserSummary,
  PageAccessLog,
  ProjectRole,
  ProjectSummary,
  DeletionPreview,
  ProjectMember,
  MyProfile,
  OtpReissueStart,
  McpKeyView,
  McpKeyIssueRequest,
  IssuedMcpKey,
} from '../types';

export async function loginStep1(username: string, password: string) {
  const res = await fetch(`${API_BASE}/auth/login/step1`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    credentials: 'include',
    body: JSON.stringify({ username, password }),
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: '로그인 실패' }));
    throw new Error(err.message || '로그인 실패');
  }
  return res.json();
}

export async function loginStep2(username: string, otpCode: string): Promise<AuthSessionUser> {
  const res = await fetch(`${API_BASE}/auth/login/step2`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    credentials: 'include',
    body: JSON.stringify({ username, otpCode }),
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: 'OTP 검증 실패' }));
    throw new Error(err.message || 'OTP 검증 실패');
  }
  return res.json();
}

export async function fetchSession(): Promise<AuthSessionUser | null> {
  try {
    const res = await fetch(`${API_BASE}/auth/session`, {
      credentials: 'include',
    });
    if (!res.ok) return null;
    return await res.json();
  } catch (e) {
    return null;
  }
}

export type SessionResult =
  | { status: 'ok'; user: AuthSessionUser }
  | { status: 'unauthorized' }
  | { status: 'error' };

/** 401만 'unauthorized'로 구분한다. 네트워크 오류/5xx 는 'error' (세션 상태 유지용). */
export async function fetchSessionResult(): Promise<SessionResult> {
  try {
    const res = await fetch(`${API_BASE}/auth/session`, { credentials: 'include' });
    if (res.status === 401) return { status: 'unauthorized' };
    if (!res.ok) return { status: 'error' };
    return { status: 'ok', user: await res.json() };
  } catch (e) {
    return { status: 'error' };
  }
}

export async function logout(): Promise<void> {
  await fetch(`${API_BASE}/auth/logout`, {
    method: 'POST',
    credentials: 'include',
  });
}

export async function logPageAccess(menuCode: string, path: string): Promise<void> {
  try {
    await fetch(`${API_BASE}/auth/page-access`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      credentials: 'include',
      body: JSON.stringify({ menuCode, path }),
    });
  } catch (e) {
    // 감사로그 전송 실패는 UI 렌더링에 영향 주지 않음
  }
}

export async function fetchUsers(): Promise<UserSummary[]> {
  const res = await fetch(`${API_BASE}/auth/users`, { credentials: 'include' });
  if (!res.ok) return [];
  return res.json();
}

export async function createUser(data: {
  username: string;
  password: string;
  email: string;
  memberships: { projectKey: string; role: ProjectRole }[];
  superAdmin?: boolean;
}) {
  const res = await fetch(`${API_BASE}/auth/users`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    credentials: 'include',
    body: JSON.stringify(data),
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: '사용자 등록 실패' }));
    throw new Error(err.message || '사용자 등록 실패');
  }
  return res.json();
}

export async function unlockUser(userId: number) {
  const res = await fetch(`${API_BASE}/auth/users/${userId}/unlock`, {
    method: 'POST',
    credentials: 'include',
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: '잠금 해제 실패' }));
    throw new Error(err.message || '잠금 해제 실패');
  }
  return res.json();
}

export async function deleteUser(userId: number): Promise<void> {
  const res = await fetch(`${API_BASE}/auth/users/${userId}`, {
    method: 'DELETE',
    credentials: 'include',
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: '사용자 삭제 실패' }));
    throw new Error(err.message || '사용자 삭제 실패');
  }
}

/** 계정이 잠기거나(423) 로그인 세션이 끊기면(401) 앱이 로그인 화면으로 돌아가도록 알린다 */
export const SESSION_ENDED_EVENT = 'daram:session-ended';

function notifySessionEndedIfNeeded(status: number, message: string) {
  if (status === 401 || status === 423) {
    window.dispatchEvent(new CustomEvent<string>(SESSION_ENDED_EVENT, {
      detail: status === 401 ? '로그인 세션이 끊겼습니다. 다시 로그인하세요.' : message,
    }));
  }
}

async function postJson<T>(path: string, body: unknown, fallback: string): Promise<T> {
  const res = await fetch(`${API_BASE}${path}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    credentials: 'include',
    body: JSON.stringify(body ?? {}),
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) {
    const message = data?.message || fallback;
    notifySessionEndedIfNeeded(res.status, message);
    throw new Error(message);
  }
  return data as T;
}

/** 임시 비밀번호 발급 (최고 관리자). 값은 이 응답에서만 볼 수 있다. */
export async function issueTemporaryPassword(userId: number): Promise<string> {
  const data = await postJson<{ temporaryPassword: string }>(
    `/auth/users/${userId}/reset-password`, {}, '임시 비밀번호 발급 실패');
  return data.temporaryPassword;
}

/** OTP 초기화 (최고 관리자). 대상은 다음 로그인 때 QR 로 다시 등록한다. */
export async function resetUserOtp(userId: number): Promise<void> {
  await postJson(`/auth/users/${userId}/reset-otp`, {}, 'OTP 초기화 실패');
}

export async function fetchMyProfile(): Promise<MyProfile> {
  const res = await fetch(`${API_BASE}/auth/me`, { credentials: 'include' });
  if (!res.ok) {
    notifySessionEndedIfNeeded(res.status, '내 정보를 불러오지 못했습니다.');
    throw new Error('내 정보를 불러오지 못했습니다.');
  }
  return res.json();
}

export async function changeMyPassword(currentPassword: string, newPassword: string): Promise<void> {
  await postJson('/auth/me/password', { currentPassword, newPassword }, '비밀번호 변경 실패');
}

export async function startOtpReissue(currentPassword: string, otpCode: string): Promise<OtpReissueStart> {
  return postJson<OtpReissueStart>('/auth/me/otp/start', { currentPassword, otpCode }, 'OTP 재발급을 시작하지 못했습니다.');
}

export async function confirmOtpReissue(otpCode: string): Promise<void> {
  await postJson('/auth/me/otp/confirm', { otpCode }, '새 OTP 확인 실패');
}

async function fetchMcpKeys(path: string): Promise<McpKeyView[]> {
  const res = await fetch(`${API_BASE}${path}`, { credentials: 'include' });
  const data = await res.json().catch(() => null);
  if (!res.ok || !Array.isArray(data)) {
    const message = data?.message || 'MCP 키 목록을 불러오지 못했습니다.';
    notifySessionEndedIfNeeded(res.status, message);
    throw new Error(message);
  }
  return data;
}

export async function fetchMyMcpKeys(): Promise<McpKeyView[]> {
  return fetchMcpKeys('/auth/me/mcp-keys');
}

/** MCP 키 발급. 원문(rawKey)은 이 응답에서만 볼 수 있다. */
export async function issueMcpKey(body: McpKeyIssueRequest): Promise<IssuedMcpKey> {
  const issued = await postJson<IssuedMcpKey | null>('/auth/me/mcp-keys', body, 'MCP 키를 발급하지 못했습니다.');
  if (typeof issued?.rawKey !== 'string' || !issued.rawKey) {
    throw new Error('키가 만들어졌을 수 있지만 내용을 받지 못했습니다. 목록에서 확인해 폐기한 뒤 다시 발급하세요.');
  }
  return issued;
}

export async function revokeMyMcpKey(keyId: number): Promise<void> {
  await postJson(`/auth/me/mcp-keys/${keyId}/revoke`, {}, 'MCP 키를 폐기하지 못했습니다.');
}

/** 다른 사용자의 MCP 키 목록 (최고 관리자) */
export async function fetchUserMcpKeys(userId: number): Promise<McpKeyView[]> {
  return fetchMcpKeys(`/auth/users/${userId}/mcp-keys`);
}

/** 다른 사용자의 MCP 키 폐기 (최고 관리자) */
export async function revokeUserMcpKey(userId: number, keyId: number): Promise<void> {
  await postJson(`/auth/users/${userId}/mcp-keys/${keyId}/revoke`, {}, 'MCP 키를 폐기하지 못했습니다.');
}

export async function fetchPageAccessLogs(page = 0, size = 30): Promise<PageAccessLog[]> {
  const res = await fetch(`${API_BASE}/auth/page-access-logs?page=${page}&size=${size}`, { credentials: 'include' });
  if (!res.ok) return [];
  const data = await res.json();
  return Array.isArray(data?.content) ? data.content : [];
}

// ==================== Batch Governance APIs ====================

export async function fetchBatchJobs(projectKey: string, envType: EnvironmentType) {
  const res = await fetch(`${API_BASE}/batches/${projectKey}/${envType}`, { credentials: 'include' });
  if (!res.ok) return [];
  const data = await res.json();
  return Array.isArray(data) ? data : [];
}

export async function createBatchJob(
  projectKey: string,
  envType: EnvironmentType,
  payload: {
    jobKey: string;
    jobName: string;
    description?: string;
    cronExpression?: string;
    enabled?: boolean;
    allowConcurrent?: boolean;
    defaultParamsJson?: string;
  }
) {
  const res = await fetch(`${API_BASE}/batches/${projectKey}/${envType}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    credentials: 'include',
    body: JSON.stringify(payload),
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: '배치 잡 등록 실패' }));
    throw new Error(err.message || '배치 잡 등록 실패');
  }
  return res.json();
}

export async function updateBatchJob(
  projectKey: string,
  envType: EnvironmentType,
  jobKey: string,
  payload: {
    jobName: string;
    description?: string;
    cronExpression?: string;
    allowConcurrent?: boolean;
    defaultParamsJson?: string;
  }
) {
  const res = await fetch(`${API_BASE}/batches/${projectKey}/${envType}/${encodeURIComponent(jobKey)}`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    credentials: 'include',
    body: JSON.stringify(payload),
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: '배치 잡 수정 실패' }));
    throw new Error(err.message || '배치 잡 수정 실패');
  }
  return res.json();
}

export async function toggleBatchJob(projectKey: string, envType: EnvironmentType, jobKey: string, reason?: string) {
  const res = await fetch(`${API_BASE}/batches/${projectKey}/${envType}/${encodeURIComponent(jobKey)}/toggle`, {
    method: 'PATCH',
    headers: { 'Content-Type': 'application/json' },
    credentials: 'include',
    body: JSON.stringify({ reason }),
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: 'Kill-Switch 전환 실패' }));
    throw new Error(err.message || 'Kill-Switch 전환 실패');
  }
  return res.json();
}

export async function deleteBatchJob(projectKey: string, envType: EnvironmentType, jobKey: string): Promise<void> {
  const res = await fetch(`${API_BASE}/batches/${projectKey}/${envType}/${encodeURIComponent(jobKey)}`, {
    method: 'DELETE',
    credentials: 'include',
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: '배치 잡 삭제 실패' }));
    throw new Error(err.message || '배치 잡 삭제 실패');
  }
}

export async function triggerBatchJob(
  projectKey: string,
  envType: EnvironmentType,
  jobKey: string,
  paramsJson?: string,
  reason?: string
) {
  const res = await fetch(`${API_BASE}/batches/${projectKey}/${envType}/${encodeURIComponent(jobKey)}/trigger`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    credentials: 'include',
    body: JSON.stringify({ paramsJson, reason }),
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: '수동 실행 요청 실패' }));
    throw new Error(err.message || '수동 실행 요청 실패');
  }
  return res.json();
}

export async function stopBatchExecution(projectKey: string, envType: EnvironmentType, executionId: string) {
  const res = await fetch(
    `${API_BASE}/batches/${projectKey}/${envType}/executions/${encodeURIComponent(executionId)}/stop`,
    { method: 'POST', credentials: 'include' }
  );
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: '강제 중단 요청 실패' }));
    throw new Error(err.message || '강제 중단 요청 실패');
  }
  return res.json();
}

export async function fetchBatchExecutions(projectKey: string, envType: EnvironmentType, jobKey?: string, limit = 30) {
  const query = new URLSearchParams({ limit: String(limit) });
  if (jobKey) query.set('jobKey', jobKey);
  const res = await fetch(`${API_BASE}/batches/${projectKey}/${envType}/executions?${query.toString()}`, {
    credentials: 'include',
  });
  if (!res.ok) return [];
  const data = await res.json();
  return Array.isArray(data) ? data : [];
}

export async function previewCron(cron: string) {
  const res = await fetch(`${API_BASE}/batches/cron-preview?cron=${encodeURIComponent(cron)}`, {
    credentials: 'include',
  });
  if (!res.ok) {
    return { valid: false, message: 'Cron 검증 API 오류', nextExecutionTimes: [] };
  }
  return res.json();
}


// ==================== Project RBAC / Admin APIs ====================

/** HTTP 상태를 함께 전달하는 API 오류 (423/401 등 분기 처리용) */
export class ApiError extends Error {
  status: number;
  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

async function jsonOrThrow<T>(res: Response, fallback: string): Promise<T> {
  if (!res.ok) {
    const err = await res.json().catch(() => ({}));
    throw new ApiError(res.status, err.message || fallback);
  }
  return res.json();
}

const jsonInit = (method: string, body?: unknown): RequestInit => ({
  method,
  headers: { 'Content-Type': 'application/json' },
  credentials: 'include',
  body: body === undefined ? undefined : JSON.stringify(body),
});

export async function fetchAdminProjects(): Promise<ProjectSummary[]> {
  const res = await fetch(`${API_BASE}/admin/projects`, { credentials: 'include' });
  return jsonOrThrow(res, '프로젝트 목록 조회 실패');
}

export async function createProject(data: {
  projectKey: string;
  name: string;
  description?: string;
  initialOperatorUserId?: number | null;
}): Promise<ProjectSummary> {
  const res = await fetch(`${API_BASE}/admin/projects`, jsonInit('POST', data));
  return jsonOrThrow(res, '프로젝트 등록 실패');
}

export async function updateProject(projectKey: string, data: { name: string; description?: string }): Promise<ProjectSummary> {
  const res = await fetch(`${API_BASE}/admin/projects/${encodeURIComponent(projectKey)}`, jsonInit('PUT', data));
  return jsonOrThrow(res, '프로젝트 수정 실패');
}

export async function archiveProject(projectKey: string): Promise<{ status: string }> {
  const res = await fetch(`${API_BASE}/admin/projects/${encodeURIComponent(projectKey)}/archive`, jsonInit('POST'));
  return jsonOrThrow(res, '프로젝트 보관 실패');
}

export async function restoreProject(projectKey: string): Promise<{ status: string }> {
  const res = await fetch(`${API_BASE}/admin/projects/${encodeURIComponent(projectKey)}/restore`, jsonInit('POST'));
  return jsonOrThrow(res, '프로젝트 복구 실패');
}

export async function fetchDeletionPreview(projectKey: string): Promise<DeletionPreview> {
  const res = await fetch(`${API_BASE}/admin/projects/${encodeURIComponent(projectKey)}/deletion-preview`, {
    credentials: 'include',
  });
  return jsonOrThrow(res, '삭제 미리보기 조회 실패');
}

/** 영구 삭제. 409: 사전조건/OTP 불일치, 423: OTP 5회 실패(세션 무효화), 401: 세션 만료 */
export async function deleteProjectPermanently(
  projectKey: string,
  confirmProjectKey: string,
  otpCode: string
): Promise<{ deleted: Record<string, number> }> {
  const res = await fetch(
    `${API_BASE}/admin/projects/${encodeURIComponent(projectKey)}`,
    jsonInit('DELETE', { confirmProjectKey, otpCode })
  );
  return jsonOrThrow(res, '프로젝트 영구 삭제 실패');
}

export async function fetchProjectMembers(projectKey: string): Promise<ProjectMember[]> {
  const res = await fetch(`${API_BASE}/projects/${encodeURIComponent(projectKey)}/members`, { credentials: 'include' });
  return jsonOrThrow(res, '멤버 목록 조회 실패');
}

/** 신규 멤버 추가 (정확한 username). 404: 대상 사용자를 찾을 수 없음, 409: 이미 멤버 */
export async function addProjectMember(projectKey: string, username: string, role: ProjectRole): Promise<ProjectMember> {
  const res = await fetch(`${API_BASE}/projects/${encodeURIComponent(projectKey)}/members`, jsonInit('POST', { username, role }));
  return jsonOrThrow(res, '멤버 추가 실패');
}

/** 기존 멤버의 역할 변경 */
export async function changeProjectMemberRole(projectKey: string, userId: number, role: ProjectRole): Promise<ProjectMember> {
  const res = await fetch(`${API_BASE}/projects/${encodeURIComponent(projectKey)}/members/${userId}`, jsonInit('PUT', { role }));
  return jsonOrThrow(res, '역할 변경 실패');
}

export async function revokeProjectMember(projectKey: string, userId: number): Promise<void> {
  const res = await fetch(`${API_BASE}/projects/${encodeURIComponent(projectKey)}/members/${userId}`, jsonInit('DELETE'));
  await jsonOrThrow(res, '멤버 회수 실패');
}

export async function lookupUser(projectKey: string, username: string): Promise<{ id: number; username: string }> {
  const res = await fetch(
    `${API_BASE}/projects/${encodeURIComponent(projectKey)}/members/lookup?username=${encodeURIComponent(username)}`,
    { credentials: 'include' }
  );
  return jsonOrThrow(res, '사용자를 찾을 수 없습니다.');
}

// --- SDK 클라이언트 관리 (서비스별 API 키) ---
async function sdkJsonOrThrow<T>(res: Response, fallback: string): Promise<T> {
  if (!res.ok) {
    const err = await res.json().catch(() => ({}));
    const msg = err.message || fallback;
    throw new ApiError(res.status, err.code ? `${msg} (${err.code})` : msg);
  }
  return res.json();
}

const sdkBase = (projectKey: string) => `${API_BASE}/admin/projects/${encodeURIComponent(projectKey)}/sdk-clients`;

export async function fetchSdkClients(projectKey: string): Promise<SdkClientList> {
  const res = await fetch(sdkBase(projectKey), { credentials: 'include' });
  return sdkJsonOrThrow(res, 'SDK 클라이언트 목록 조회 실패');
}

export async function createSdkClient(
  projectKey: string,
  data: { envType: EnvironmentType; clientName: string }
): Promise<SdkIssuedKey> {
  const res = await fetch(sdkBase(projectKey), jsonInit('POST', data));
  return sdkJsonOrThrow(res, 'SDK 클라이언트 등록 실패');
}

export async function rotateSdkClientKey(projectKey: string, clientId: number, graceHours?: number): Promise<SdkIssuedKey> {
  const res = await fetch(
    `${sdkBase(projectKey)}/${clientId}/rotate`,
    jsonInit('POST', graceHours === undefined ? undefined : { graceHours })
  );
  return sdkJsonOrThrow(res, '키 교체 실패');
}

export async function revokeSdkClient(projectKey: string, clientId: number): Promise<{ success: boolean }> {
  const res = await fetch(`${sdkBase(projectKey)}/${clientId}/revoke`, jsonInit('POST'));
  return sdkJsonOrThrow(res, 'SDK 클라이언트 폐기 실패');
}

/** 프로젝트 멤버(VIEWER+)용 읽기 전용 목록. 권한 없음(403)은 ApiError로 전달된다. */
export async function fetchProjectSdkClients(projectKey: string): Promise<SdkClientMemberView[]> {
  const res = await fetch(`${API_BASE}/projects/${encodeURIComponent(projectKey)}/sdk-clients`, { credentials: 'include' });
  const data = await sdkJsonOrThrow<SdkClientMemberView[]>(res, 'SDK 클라이언트 조회 실패');
  return Array.isArray(data) ? data : [];
}

/** 서비스별 정책 사용 현황(누락/기본값 폴백). 실패 시 throw. */
export async function fetchPolicyUsage(projectKey: string, envType: EnvironmentType): Promise<PolicyUsageResponse> {
  const res = await fetch(
    `${API_BASE}/projects/${encodeURIComponent(projectKey)}/policy-usage?envType=${encodeURIComponent(envType)}`,
    { credentials: 'include' }
  );
  return sdkJsonOrThrow<PolicyUsageResponse>(res, '정책 사용 현황 조회 실패');
}
