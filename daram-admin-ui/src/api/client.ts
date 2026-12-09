import {
  ConfigurationSnapshot,
  DraftEntity,
  EnvironmentType,
  MonitoringSummary,
  Project,
  SecretItem,
  SnapshotEntity,
  ApiCallRecord,
  AuditLog
} from '../types';

const API_BASE = '/api/v1';

export async function fetchProjects(): Promise<Project[]> {
  try {
    const res = await fetch(`${API_BASE}/projects`);
    if (!res.ok) return [];
    const data = await res.json();
    return Array.isArray(data) ? data : [];
  } catch (e) {
    console.error('Failed to fetch projects', e);
    return [];
  }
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
  snapshot: ConfigurationSnapshot,
  operator = 'admin'
): Promise<DraftEntity> {
  const res = await fetch(`${API_BASE}/configs/${projectKey}/${envType}/draft`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-Operator': operator },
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

export async function requestApproval(projectKey: string, envType: EnvironmentType, operator = 'operator') {
  const res = await fetch(`${API_BASE}/configs/${projectKey}/${envType}/request-approval`, {
    method: 'POST',
    headers: { 'X-Operator': operator },
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: 'Request approval failed' }));
    throw new Error(err.message || 'Request approval failed');
  }
  return res.json();
}

export async function approveDraft(projectKey: string, envType: EnvironmentType, approver = 'approver1') {
  const res = await fetch(`${API_BASE}/configs/${projectKey}/${envType}/approve`, {
    method: 'POST',
    headers: { 'X-Operator': approver },
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: 'Approval failed' }));
    throw new Error(err.message || 'Approval failed');
  }
  return res.json();
}

export async function rejectDraft(projectKey: string, envType: EnvironmentType, reason: string, approver = 'approver1') {
  const res = await fetch(`${API_BASE}/configs/${projectKey}/${envType}/reject`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-Operator': approver },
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

export async function publishSnapshot(projectKey: string, envType: EnvironmentType, operator = 'admin'): Promise<SnapshotEntity> {
  const res = await fetch(`${API_BASE}/configs/${projectKey}/${envType}/publish`, {
    method: 'POST',
    headers: { 'X-Operator': operator },
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: 'Publish failed' }));
    throw new Error(err.message || 'Publish failed');
  }
  return res.json();
}

export async function rollbackSnapshot(projectKey: string, envType: EnvironmentType, targetVersion: number, operator = 'admin'): Promise<SnapshotEntity> {
  const res = await fetch(`${API_BASE}/configs/${projectKey}/${envType}/rollback/${targetVersion}`, {
    method: 'POST',
    headers: { 'X-Operator': operator },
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

export async function createSecret(projectKey: string, envType: EnvironmentType, secretKey: string, plainValue: string, operator = 'admin'): Promise<SecretItem> {
  const res = await fetch(`${API_BASE}/secrets/${projectKey}/${envType}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', 'X-Operator': operator },
    body: JSON.stringify({ secretKey, plainValue }),
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: 'Create secret failed' }));
    throw new Error(err.message || 'Create secret failed');
  }
  return res.json();
}

export async function deleteSecret(projectKey: string, envType: EnvironmentType, refId: string, operator = 'admin'): Promise<void> {
  const res = await fetch(`${API_BASE}/secrets/${projectKey}/${envType}/${refId}`, {
    method: 'DELETE',
    headers: { 'X-Operator': operator },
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

import { AuthSessionUser, UserSummary, UserGroup, PageAccessLog } from '../types';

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

export async function createUser(data: { username: string; password: string; email: string; role: string; groupId: number }) {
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

export async function updateUserGroup(userId: number, groupId: number) {
  const res = await fetch(`${API_BASE}/auth/users/${userId}/group`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    credentials: 'include',
    body: JSON.stringify({ groupId }),
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: '권한 그룹 변경 실패' }));
    throw new Error(err.message || '권한 그룹 변경 실패');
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

export async function resetUserPassword(userId: number, newPassword: string): Promise<void> {
  const res = await fetch(`${API_BASE}/auth/users/${userId}/reset-password`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    credentials: 'include',
    body: JSON.stringify({ newPassword }),
  });
  if (!res.ok) {
    const err = await res.json().catch(() => ({ message: '비밀번호 재설정 실패' }));
    throw new Error(err.message || '비밀번호 재설정 실패');
  }
}

export async function fetchGroups(): Promise<UserGroup[]> {
  const res = await fetch(`${API_BASE}/auth/groups`, { credentials: 'include' });
  if (!res.ok) return [];
  return res.json();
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
