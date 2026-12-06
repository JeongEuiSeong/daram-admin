# 02. 기능 명세, 데이터베이스 스키마 및 API 맵

## 1. 구현된 전체 기능 상세

### 1.1. 금융권 수준의 보안 및 인증/인가 (Control Plane)
- **2FA Google OTP (RFC 6238 TOTP):**
  - 순수 Java `HmacSHA1` + Base32 알고리즘으로 30초 단위(±1 슬롯 오차 허용) TOTP 검증 ([TotpUtil.java](file:///Users/jes/workspace/daram-admin/daram-management-api/src/main/java/com/daram/admin/management/security/totp/TotpUtil.java)).
  - 최초 로그인 시 `REQUIRE_OTP_SETUP` 단계에서 Secret Key 및 `otpauth://` URL 발급.
- **5회 실패 계정 잠금 (`LOCKED`) & 90일 미접속 휴면 (`DORMANT`):**
  - 비밀번호 또는 OTP 5회 연속 실패 시 즉시 `LOCKED` 전환 (트랜잭션 롤백과 분리된 `noRollbackFor` 처리로 실패 카운트 보존 — [AuthService.java](file:///Users/jes/workspace/daram-admin/daram-management-api/src/main/java/com/daram/admin/management/service/AuthService.java)).
  - 마지막 로그인 후 90일 경과 시 `DORMANT` 자동 전환.
  - `SUPER_ADMIN`만 계정 잠금 해제, 휴면 복구, 비밀번호 강제 재설정(비밀번호 복잡도 [PasswordValidator.java](file:///Users/jes/workspace/daram-admin/daram-management-api/src/main/java/com/daram/admin/management/security/policy/PasswordValidator.java) 적용), 계정 삭제 가능.
- **세션 쿠키 보안 & 중복 로그인 차단:**
  - 쿠키(`DARAM_SESSION_ID`) `HttpOnly`, 15분 유휴 타임아웃 (`server.servlet.session.timeout: 15m`), 중복 로그인 감지 시 구 세션 즉시 무효화.
- **화면 & 백엔드 API 2중 RBAC (`canRead` / `canWrite`):**
  - UI: [Sidebar.tsx](file:///Users/jes/workspace/daram-admin/daram-admin-ui/src/components/Sidebar.tsx) 및 각 페이지에서 `allowedMenus`의 `canRead` / `canWrite`에 따라 메뉴 필터링과 등록·수정·삭제·배포·토글 버튼 제어 (`VIEWER_GROUP` 접근 시 읽기 전용 배지 표출).
  - Backend: [RbacAccessInterceptor.java](file:///Users/jes/workspace/daram-admin/daram-management-api/src/main/java/com/daram/admin/management/security/interceptor/RbacAccessInterceptor.java)가 모든 REST 요청(`PUBLIC_PATHS` 제외)에 대해 쓰기 HTTP 메서드(`POST`, `PUT`, `DELETE`, `PATCH`)와 `canWrite` 권한을 검증하여 비인가 시 `403 Forbidden` 차단 및 감사 로그 기록.
- **감사 및 화면 접근 이력:**
  - 화면 진입마다 `page_access_logs` 기록 (IP, User-Agent, 메뉴 코드).
  - 주요 변경(설정·시크릿·계정·배치) 시 `audit_logs`에 `before_diff` / `after_diff` JSON 기록 ([AuditLogService.java](file:///Users/jes/workspace/daram-admin/daram-management-api/src/main/java/com/daram/admin/management/audit/AuditLogService.java)).

---

### 1.2. 설정 거버넌스, 시크릿 & 스냅샷 배포 파이프라인
- **3단계 계층 구조 (`External System` $\rightarrow$ `API Group` $\rightarrow$ `API Definition`):**
  - 시스템 단위의 `baseUrl`, 인증 방식(`NO_AUTH`, `API_KEY`, `BEARER`, `BASIC`, `OAUTH2_CLIENT_CREDENTIALS` — 백엔드 `AuthType` enum과 1:1) 및 연결 시크릿(`secretReference`), 기본 Resilience4j 설정을 API 단위(인증 방식·`secretRefId`·Content-Type·헤더)로 상속/오버라이드 관리 ([ApiConfigPage.tsx](file:///Users/jes/workspace/daram-admin/daram-admin-ui/src/pages/ApiConfigPage.tsx)).
- **Feature Flags & System Policies:**
  - **Feature Flags:** 결정론적 해시(`HashUtil.calculateUserBucket`) 기반 퍼센트 롤아웃(0~100%), 화이트리스트 사용자/그룹 타깃팅, Kill-Switch 토글 ([FeatureFlagClient.java](file:///Users/jes/workspace/daram-admin/daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/flag/FeatureFlagClient.java)).
  - **System Policies:** `STRING`, `NUMBER`, `BOOLEAN`, `JSON` 타입 안전 런타임 정책 동적 조회 ([SystemPolicyClient.java](file:///Users/jes/workspace/daram-admin/daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/policy/SystemPolicyClient.java)).
- **Draft $\rightarrow$ 정적 검증 $\rightarrow$ 승인(PROD) $\rightarrow$ Immutable Snapshot Publish & 1-Click Rollback:**
  - 변경 사항은 Draft 상태로 저장 후 정적 검증을 통과해야 배포 가능하며, `PROD` 환경은 승인 워크플로(`REQUEST_APPROVAL` $\rightarrow$ `APPROVE`/`REJECT`)를 거칩니다.
  - 배포 시 SHA-256 무결성 해시가 부여된 불변 스냅샷으로 저장되며, 과거 버전으로 1-Click 롤백을 지원합니다.
- **AES-256-GCM 봉투 암호화 시크릿 관리:**
  - 외부 API 키 등 비밀값 원문은 스냅샷 JSON에 포함하지 않고 `secretRefId`만 참조합니다.
  - 1회용 데이터 키(DEK) + 마스터 키(KEK) 2중 암호화로 DB에 보관하며, UI에서 신규 등록·키 회전(재암호화)·삭제 가능 ([SecretsPage.tsx](file:///Users/jes/workspace/daram-admin/daram-admin-ui/src/pages/SecretsPage.tsx)).

---

### 1.3. SDK 분산 트랜잭션 & 회복탄력성 (`daram-sdk-spring-boot-starter`)
- **분산 멱등성 가드 (`@Idempotent`):**
  - SpEL 또는 HTTP 헤더(`X-Idempotency-Key`) 기반 키 추출, 동시 요청 `409 Conflict` 차단, 완료된 요청은 비즈니스 로직 재실행 없이 저장된 `ResponseEntity` 즉시 반환, 실패 시 `releaseOnFailure=true`로 자동 락 해제 ([IdempotentAspect.java](file:///Users/jes/workspace/daram-admin/daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/idempotency/IdempotentAspect.java)).
- **트랜잭셔널 아웃박스 (`DaramOutboxPublisher` / `JdbcOutboxStore`):**
  - 비즈니스 DB 트랜잭션과 동일 커넥션으로 `daram_outbox_events`에 `PENDING` 원자적 저장 $\rightarrow$ `afterCommit()` 비동기 발행 $\rightarrow$ [OutboxRelayScheduler.java](file:///Users/jes/workspace/daram-admin/daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/outbox/OutboxRelayScheduler.java)가 5초마다 미발행 건 재시도(최대 5회 후 `FAILED` 격리).
  - 수신처가 여러 곳인 경우(웹훅 Fan-out) `destinationTopic`별로 행을 쪼개어 발행하면 수신처별 실패/재시도를 독립 격리할 수 있습니다.
- **분산 Saga 오케스트레이터 (`SagaCoordinator`):**
  - Fluent Builder DSL(`step().action().compensate()`)로 다단계 분산 로직 정의, 중간 단계 예외 시 기완료된 단계들을 역순(LIFO)으로 자동 보상 롤백.
- **외부 연동 래퍼 (`PartnerApiClient` & `DaramResilienceExecutor`):**
  - 스냅샷 기반 URL/헤더/인증 자동 주입(Secret Resolver 연동), Resilience4j CircuitBreaker + Retry 적용, 비동기 호출 텔레메트리 버퍼링 전송([HttpTelemetryPublisher.java](file:///Users/jes/workspace/daram-admin/daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/telemetry/HttpTelemetryPublisher.java)).

---

### 1.4. 분산 배치 거버넌스 & Kill-Switch 안전장치 (Control Plane ↔ SDK Worker)
- **Strict DB-First (B안):**
  - 워커 코드([`@DaramBatchJob`](file:///Users/jes/workspace/daram-admin/daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/batch/DaramBatchJob.java))에는 식별 키(`key`)만 선언하며, 배치명·설명·Cron 스케줄·활성 여부는 오직 Control Plane DB(`batch_jobs`)가 정본입니다.
  - DB에 선등록되지 않은 워커 핸들러는 자동 생성하거나 실행하지 않습니다.
- **동적 Cron 무중단 재스케줄링:**
  - Admin UI에서 Spring 6필드 Cron 수정(실시간 문법 검증 + 다음 3회 실행 예정 시각 미리보기 + 프리셋) 시 `configVersion`이 증가하며, [DaramBatchCoordinator.java](file:///Users/jes/workspace/daram-admin/daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/batch/DaramBatchCoordinator.java)가 5초 폴링으로 기존 예약을 해제(`cancel(false)`)하고 새 `CronTrigger`를 즉시 반영합니다.
- **Pull 명령 큐 & 중앙 DB 분산 락:**
  - 수동 실행(`RUN`) / 안전 중단(`STOP`) 명령을 `batch_trigger_commands`에 적재하면 워커가 3초마다 원자적 선점 쿼리(`claimCommandAtomically`)로 1대만 실행합니다.
  - 다중 워커 환경에서도 `batch_distributed_locks` 기반 중앙 DB 락([BatchDistributedLockRepository.java](file:///Users/jes/workspace/daram-admin/daram-management-api/src/main/java/com/daram/admin/management/repository/BatchDistributedLockRepository.java))으로 중복 실행을 차단합니다(`SKIPPED_LOCKED`).
- **Kill-Switch 2단계 오클릭 방지 안전장치:**
  - 원클릭 즉시 비활성화를 제거하고 전용 확인 모달([BatchManagementPage.tsx](file:///Users/jes/workspace/daram-admin/daram-admin-ui/src/pages/BatchManagementPage.tsx))에서 **중단 사유 필수 입력**(백엔드 검증 + `audit_logs` 저장) + **Job Key 직접 타이핑 확인**을 요구합니다.
  - `KILLED` 상태 배치가 존재할 경우 화면 상단에 지속 경고 배너를 노출합니다.

---

## 2. 데이터베이스 스키마 요약 (Flyway Migrations)

| 마이그레이션 파일 | 생성 테이블 / 역할 |
| :--- | :--- |
| [V1__init_schema.sql](file:///Users/jes/workspace/daram-admin/daram-management-api/src/main/resources/db/migration/V1__init_schema.sql) | `projects`, `configuration_drafts`, `configuration_snapshots`, `outbox_events`, `audit_logs`, `secrets`, `users`, `runtime_instances`, `api_call_records`, `api_call_payloads`, `test_jobs` |
| [V2__auth_rbac_audit.sql](file:///Users/jes/workspace/daram-admin/daram-management-api/src/main/resources/db/migration/V2__auth_rbac_audit.sql) | `user_groups`, `menus` (1~11), `group_menus`, `page_access_logs`, `users` 보안 컬럼 확장(`status`, `failed_login_attempts`, `otp_secret` 등), `audit_logs` Diff 컬럼 확장 |
| [V3__batch_governance.sql](file:///Users/jes/workspace/daram-admin/daram-management-api/src/main/resources/db/migration/V3__batch_governance.sql) | `batch_jobs`, `batch_trigger_commands`, `batch_job_executions`, `batch_distributed_locks`, `BATCH_GOVERNANCE` 메뉴(id=12) 및 샘플 배치 2종 시드 |
| [V4__batch_execution_metrics.sql](file:///Users/jes/workspace/daram-admin/daram-management-api/src/main/resources/db/migration/V4__batch_execution_metrics.sql) | `batch_job_executions.metrics_json` 추가 (잡이 `ctx.addMetric()`으로 보고한 업무 지표, 예: 수신/저장 건수) |
| [V5__batch_execution_heartbeat.sql](file:///Users/jes/workspace/daram-admin/daram-management-api/src/main/resources/db/migration/V5__batch_execution_heartbeat.sql) | `batch_job_executions.last_heartbeat_at` 추가 (SDK 실행 하트비트 시각, Worker Lost 판정 기준) |
| *(SDK 서비스 측 자동 생성)* | `daram_outbox_events` ([JdbcOutboxStore.java](file:///Users/jes/workspace/daram-admin/daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/outbox/JdbcOutboxStore.java)가 서비스 DB에 생성) |

---

## 3. Management API 주요 엔드포인트 (`:8080`)

| 영역 | Base Path | 주요 엔드포인트 & 역할 | 인증/인가 |
| :--- | :--- | :--- | :--- |
| **인증 / 사용자** | `/api/v1/auth` | `POST /login/step1`, `POST /login/step2` (OTP), `GET /session`, `POST /logout`, `POST /page-access`, `GET/POST /users`, `POST /users/{id}/unlock`, `PUT /users/{id}/group`, `DELETE /users/{id}`, `POST /users/{id}/reset-password`, `GET /groups`, `GET /page-access-logs` | `login/*`, `session` 공개 / 나머지는 세션 + RBAC |
| **프로젝트** | `/api/v1/projects` | `GET /`, `GET /{projectKey}`, `POST /` | 세션 + RBAC |
| **설정 / 스냅샷** | `/api/v1/configs/{projectKey}/{envType}` | `GET/POST /draft`, `POST /validate`, `POST /request-approval`, `POST /approve`, `POST /reject`, `POST /publish`, `POST /rollback/{targetVersion}`, `GET /snapshots`, `GET /snapshots/latest` | 세션 + RBAC |
| **시크릿** | `/api/v1/secrets/{projectKey}/{envType}` | `GET /`, `POST /` (등록/키 회전), `DELETE /{refId}` | 세션 + RBAC |
| **모니터링 / 감사** | `/api/v1/monitoring`, `/api/v1/audit-logs` | `GET /monitoring/summary`, `/records`, `/records/{id}/payload`, `GET /audit-logs` | 세션 + RBAC |
| **배치 거버넌스** | `/api/v1/batches` | `GET/POST /{proj}/{env}`, `PUT/DELETE /{proj}/{env}/{jobKey}`, `PATCH .../toggle`, `POST .../trigger`, `POST .../executions/{execId}/stop`, `GET .../executions`, `GET /cron-preview` | 세션 + RBAC |
| **SDK 동기화** | `/api/v1/sync`, `/api/v1/sync/batch`, `/api/v1/telemetry` | `GET /sync/snapshot`, `/sync/version`, `POST /sync/heartbeat`, `GET /sync/secret/{refId}`, `POST /sync/batch/register`, `GET /sync/batch/configs`, `POST /sync/batch/commands/claim`, `/executions/report`, `/locks/acquire`, `/locks/release`, `POST /telemetry/ingest` | SDK 내부 통신 (`PUBLIC_PATHS`) |
