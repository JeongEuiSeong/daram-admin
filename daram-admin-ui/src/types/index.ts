export type EnvironmentType = 'DEV' | 'QA' | 'PROD';

export type ProjectRole = 'OPERATOR' | 'VIEWER';
export type ProjectStatus = 'ACTIVE' | 'ARCHIVED';

export interface Project {
  id: number;
  projectKey: string;
  name: string;
  description?: string;
  status?: ProjectStatus;
  createdAt: string;
}

export interface ResilienceConfig {
  connectionTimeoutMs?: number;
  readTimeoutMs?: number;
  maxRetryAttempts?: number;
  initialBackoffMs?: number;
  maxBackoffMs?: number;
  circuitBreakerEnabled?: boolean;
  failureRateThreshold?: number;
  rateLimitRps?: number;
}

export interface ApiDefinition {
  apiId: string;
  name: string;
  description?: string;
  httpMethod: string;
  path: string;
  headers?: Record<string, string>;
  contentType?: string;
  authType?: string;
  secretRefId?: string;
  isIdempotent?: boolean;
  enabled?: boolean;
  resilienceConfig?: ResilienceConfig;
}

export interface ApiGroup {
  groupId: string;
  name: string;
  apis: ApiDefinition[];
}

export interface ExternalSystem {
  systemId: string;
  name: string;
  description?: string;
  baseUrl: string;
  authType?: string;
  secretReference?: SecretReference;
  defaultHeaders?: Record<string, string>;
  apiGroups: ApiGroup[];
}

/** daram-common AuthType enum 과 1:1 일치해야 함 (불일치 시 Draft 검증/스냅샷 역직렬화 실패) */
export type AuthType = 'NO_AUTH' | 'API_KEY' | 'BASIC' | 'BEARER' | 'OAUTH2_CLIENT_CREDENTIALS' | 'MTLS';

export interface SecretReference {
  refId: string;
  providerType?: 'VAULT' | 'DB_ENCRYPTED' | 'PLAINTEXT_ENV';
  keyPath?: string;
  secretKey?: string;
  version?: string;
}

export interface FeatureFlag {
  flagKey: string;
  name: string;
  description?: string;
  enabled: boolean;
  rolloutPercentage: number;
  targetedUserIds?: string[];
}

export interface SystemPolicy {
  policyKey: string;
  name: string;
  dataType: string;
  defaultValue: string;
  currentValue?: string;
}

export interface ConfigurationSnapshot {
  snapshotId?: string;
  version?: number;
  projectId: string;
  environment: EnvironmentType;
  externalSystems: ExternalSystem[];
  featureFlags: FeatureFlag[];
  systemPolicies: SystemPolicy[];
  publishedAt?: string;
  publishedBy?: string;
  snapshotHash?: string;
}

export interface DraftEntity {
  id: number;
  projectKey: string;
  envType: EnvironmentType;
  status: 'DRAFT' | 'VALIDATED' | 'VALIDATION_FAILED' | 'PENDING_APPROVAL' | 'APPROVED' | 'REJECTED' | 'PUBLISHED';
  contentJson: string;
  version: number;
  createdBy: string;
  requestedBy?: string | null;
  approvedBy?: string;
  validationError?: string;
  updatedAt: string;
}

export interface SnapshotEntity {
  id: number;
  snapshotId: string;
  projectKey: string;
  envType: EnvironmentType;
  version: number;
  contentJson: string;
  snapshotHash: string;
  publishedBy: string;
  publishedAt: string;
}

export interface SecretItem {
  refId: string;
  projectKey: string;
  envType: EnvironmentType;
  secretKey: string;
  providerType: string;
  maskedValue: string;
}

export interface MonitoringSummary {
  totalCalls: number;
  successCalls: number;
  failureCalls: number;
  successRate: number;
}

export interface ApiCallRecord {
  id: number;
  correlationId: string;
  projectKey: string;
  envType: EnvironmentType;
  systemId: string;
  apiId: string;
  httpMethod: string;
  endpoint: string;
  statusCode: number;
  responseTimeMs: number;
  isSuccess: boolean;
  errorMessage?: string;
  createdAt: string;
}

export interface AuditLog {
  id: number;
  action: string;
  targetType: string;
  targetId: string;
  operator: string;
  detailJson?: string;
  createdAt: string;
}

export interface MenuPermission {
  menuCode: string;
  menuName: string;
  path: string;
  icon?: string;
  orderNo: number;
  canRead: boolean;
  canWrite: boolean;
  apiPatterns: string[];
}

export interface AuthSessionUser {
  userId: number;
  username: string;
  email: string;
  role: 'SUPER_ADMIN' | 'PLATFORM_ADMIN' | 'PROJECT_ADMIN' | 'OPERATOR' | 'APPROVER' | 'VIEWER';
  groupCode: string;
  groupName: string;
  allowedMenus: MenuPermission[];
  /** ACTIVE 프로젝트별 역할. SUPER_ADMIN은 빈 맵(role 로 전체 권한 판단). */
  projectRoles: Record<string, ProjectRole>;
  lastLoginAt?: string;
  /** 임시 비밀번호로 로그인함: 비밀번호를 바꾸기 전까지 다른 화면을 쓸 수 없다 */
  mustChangePassword?: boolean;
}

export interface MyProfile {
  username: string;
  email: string;
  role: AuthSessionUser['role'];
  lastLoginAt?: string;
  passwordChangedAt?: string;
  mustChangePassword: boolean;
}

export interface OtpReissueStart {
  otpSecret: string;
  otpAuthUrl: string;
}

export interface UserSummary {
  id: number;
  username: string;
  email: string;
  role: string;
  status: 'ACTIVE' | 'LOCKED' | 'DORMANT';
  // 운영자 조회 시 계정 상세 필드는 null
  failedLoginAttempts?: number | null;
  lockedAt?: string | null;
  lastLoginAt?: string | null;
  passwordChangedAt?: string | null;
  groupId?: number | null;
  groupName?: string | null;
  otpEnabled?: boolean | null;
  createdAt: string;
  projectRoles: Record<string, ProjectRole>;
  /** 쓸 수 있는(폐기·만료 제외) MCP 키 수. 최고 관리자 조회에만 있다 */
  activeMcpKeyCount?: number | null;
}

/** MCP 키 목록 한 줄. status 는 저장된 값이라 만료는 expiresAt 으로 판단한다 */
export interface McpKeyView {
  id: number;
  name: string;
  prefix: string;
  projectKeys: string[];
  status: 'ACTIVE' | 'REVOKED';
  createdAt: string;
  expiresAt: string;
  lastUsedAt?: string | null;
  expiringSoon: boolean;
}

export interface McpKeyIssueRequest {
  name: string;
  projectKeys: string[];
  expiryDays: number;
}

/** MCP 키 발급 응답. rawKey 는 이 응답에서 한 번만 받는다 */
export interface IssuedMcpKey {
  id: number;
  name: string;
  prefix: string;
  rawKey: string;
  expiresAt: string;
}

export interface ProjectSummary {
  projectKey: string;
  name: string;
  description?: string | null;
  status: ProjectStatus;
  createdAt: string;
  archivedAt?: string | null;
  archivedBy?: string | null;
  memberCount: number;
  permanentDeleteAvailableAt?: string | null;
}

export interface Precondition {
  code: 'ARCHIVED_7_DAYS' | 'NO_ACTIVE_INSTANCES' | 'NO_RUNNING_BATCH' | string;
  passed: boolean;
  message: string;
}

export interface DeletionPreview {
  projectKey: string;
  deletable: boolean;
  preconditions: Precondition[];
  rowCounts: Record<string, number>;
}

export interface ProjectMember {
  userId: number;
  username: string;
  email: string;
  role: ProjectRole;
  grantedBy?: string | null;
  updatedAt?: string | null;
}

export interface UserGroup {
  id: number;
  groupCode: string;
  groupName: string;
  description?: string;
  createdAt: string;
}

export interface PageAccessLog {
  id: number;
  username: string;
  menuCode?: string;
  path: string;
  clientIp?: string;
  userAgent?: string;
  sessionId?: string;
  createdAt: string;
}

export type BatchExecutionStatus =
  | 'RUNNING'
  | 'COMPLETED'
  | 'FAILED'
  | 'STOPPED'
  | 'SKIPPED_KILL_SWITCH'
  | 'SKIPPED_LOCKED';

export interface BatchExecutionSummary {
  executionId: string;
  jobKey: string;
  triggerType: 'SCHEDULED' | 'MANUAL';
  triggeredBy: string;
  instanceId?: string;
  paramsJson?: string;
  status: BatchExecutionStatus;
  processedCount: number;
  successCount: number;
  failCount: number;
  errorMessage?: string;
  /** 잡이 보고한 업무 지표 (예: {"수신 건수": 1466, "저장 건수": 1453}), 기록 순서 보존 */
  metrics?: Record<string, number> | null;
  startedAt: string;
  finishedAt?: string;
}

export interface BatchJob {
  id: number;
  projectKey: string;
  envType: EnvironmentType;
  jobKey: string;
  jobName: string;
  description?: string;
  cronExpression?: string;
  enabled: boolean;
  allowConcurrent: boolean;
  defaultParamsJson?: string;
  configVersion: number;
  workerRegistered: boolean;
  workerAlive: boolean;
  lastWorkerSeenAt?: string;
  updatedBy?: string;
  updatedAt?: string;
  currentLockOwner?: string;
  lastExecution?: BatchExecutionSummary;
}

export interface CronPreviewResponse {
  valid: boolean;
  message: string;
  nextExecutionTimes: string[];
}

// --- SDK 클라이언트 (서비스별 API 키 인증) ---
export interface SdkClientKey {
  keyPrefix: string;
  status: string;
  expiresAt?: string | null;
  lastUsedAt?: string | null;
}

export interface SdkClient {
  id: number;
  envType: EnvironmentType;
  clientName: string;
  status: string;
  keys: SdkClientKey[];
  lastUsedAt?: string | null;
  createdAt: string;
}

export interface SdkKeylessEntry {
  envType: string;
  instanceId?: string | null;
  pathGroup?: string | null;
  lastSeenAt: string;
  hitCount: number;
}

export interface SdkClientList {
  clients: SdkClient[];
  keyless: SdkKeylessEntry[];
}

/** 발급/교체 응답. rawKey는 이 응답에서 단 한 번만 제공된다. */
export interface SdkIssuedKey {
  clientId: number;
  clientName: string;
  keyPrefix: string;
  rawKey: string;
}

/** 멤버용 읽기 전용 목록 항목 */
export interface SdkClientMemberView {
  envType: EnvironmentType;
  clientName: string;
  status: string;
  lastUsedAt?: string | null;
}

/** 서비스(SDK 클라이언트)별 정책 사용 현황 — 키 이름만, 값은 포함하지 않는다. */
export interface PolicyClientUsage {
  clientName: string;
  liveInstances: number;
  reportingInstances: number;
  declaredKeys: string[];
  missingKeys: string[];
  fallbackKeys: string[];
  lastHeartbeatAt: string | null;
}

export interface PolicyUsageResponse {
  envType: EnvironmentType;
  snapshotVersion: number | null;
  clients: PolicyClientUsage[];
}
