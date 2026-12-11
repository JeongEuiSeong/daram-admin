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
- **프로젝트 격리 RBAC (프로젝트별 역할 `OPERATOR` / `VIEWER`):**
  - 전역 역할은 `SUPER_ADMIN`(전 프로젝트·프로젝트 관리·감사 로그·계정 관리)과 일반 사용자로 나뉘고, 일반 사용자의 권한은 `project_members`의 프로젝트별 역할로만 결정됩니다. `OPERATOR`는 해당 프로젝트 읽기/쓰기와 멤버 관리, `VIEWER`는 읽기 전용입니다.
  - Backend: [RbacAccessInterceptor.java](file:///Users/jes/workspace/daram-admin/daram-management-api/src/main/java/com/daram/admin/management/security/interceptor/RbacAccessInterceptor.java)가 프로젝트를 ① 경로 변수 `projectKey` → ② 선언된 `@RequestParam projectKey` → ③ `@ProjectScoped` 리졸버 순으로 판정하고, 판정할 수 없는 핸들러는 `@ProjectAgnostic` + 전역 허용 목록에 없으면 거부합니다(fail-closed). `HandlerProjectScopeCoverageTest`가 모든 핸들러를 전수 검사합니다. 역할은 세션에 캐시하지 않고 매 요청 DB에서 조회하며(회수 즉시 반영), 쓰기 메서드(`POST`/`PUT`/`PATCH`/`DELETE`)는 `OPERATOR`만 허용하고 거부는 `PROJECT_ACCESS_DENIED`로 감사 기록합니다. SDK 경로(`/api/v1/sync/**`, `/telemetry/**`)는 콘솔 RBAC가 아니라 아래 "SDK 클라이언트 키 인증"을 받으며, 보관 프로젝트의 SDK 동작은 변하지 않습니다.
  - 2차 식별자 IDOR 차단: 시크릿 삭제·배치 일괄 중단은 경로의 프로젝트/환경으로 범위를 좁히고, 정적 검증의 시크릿 참조도 해당 프로젝트/환경으로 한정합니다.
  - 4-eyes 승인: 승인/반려는 세션 신원으로만 판정하며(`X-Operator` 헤더 제거) 승인자는 같은 프로젝트의 `OPERATOR` 또는 `SUPER_ADMIN`이되 Draft 작성자(`createdBy`)와 승인 요청자(`requestedBy`)는 둘 다 될 수 없습니다(대소문자 무시, `SUPER_ADMIN` 포함). 반려는 `PENDING_APPROVAL` 상태에서만 가능하고, Draft 재저장 시 요청자를 초기화합니다. UI는 요청자를 표시합니다. OPERATOR 권한은 SUPER_ADMIN만 부여할 수 있어 운영자가 만든 부계정은 VIEWER 뿐이며 VIEWER 는 승인 요청·승인 모두 불가합니다(부계정 자기 승인 차단, R12).
  - 메뉴: 그룹이 아닌 프로젝트 멤버십에서 `/auth/session` 호출마다 계산합니다(프로젝트 범위 메뉴 + `OPERATOR`면 사용자 관리, `SUPER_ADMIN`이면 프로젝트 관리·감사 로그). UI는 프로젝트 선택기를 배정된 프로젝트로 제한하고 역할 배지를 표시하며 `VIEWER`는 읽기 전용입니다 ([Sidebar.tsx](file:///Users/jes/workspace/daram-admin/daram-admin-ui/src/components/Sidebar.tsx)).
- **SDK 클라이언트 키 인증 (`/api/v1/sync/**`, `/api/v1/telemetry/**`):**
  - 서비스(클라이언트, 프로젝트·환경 단위)마다 키(`dk_<8자 prefix>_<32자>`)를 발급합니다. DB에는 SHA-256 해시만 저장하고 원문은 발급·교체 응답에 한 번만 포함됩니다.
  - 흐름: SDK가 `X-Daram-Client-Key`(또는 `Authorization: Bearer`) 헤더로 키 전송 $\rightarrow$ `SdkClientAuthFilter`가 prefix로 조회 후 해시를 `MessageDigest.isEqual`로 비교 $\rightarrow$ `SdkScopeGuard`가 요청·본문의 projectKey/envType을 키의 범위와 대조(빈 값은 키 범위로 채움) $\rightarrow$ 컨트롤러. 시크릿은 키 범위로 좁혀 조회하고(범위 밖 refId는 404), 하트비트·배치 실행 보고·명령은 기존 행의 소유를 쓰기 전에 검증하며, 텔레메트리 배치는 불일치가 하나라도 있으면 전체 거부합니다.
  - 전환 모드 `daram.sdk-auth.mode`: `PERMISSIVE`(기본, 키 없는 요청은 통과 + 경고 로그 + `sdk_keyless_requests` 집계) / `ENFORCE`(키 없으면 401). 키를 보낸 요청은 두 모드 모두 엄격히 검사합니다. 잘못된 값이면 기동이 실패합니다.
  - 상태 코드: `401 SDK_AUTH_INVALID`(잘못된·폐기·만료 키), `401 SDK_AUTH_REQUIRED`(ENFORCE에서 키 없음), `403 SDK_SCOPE_MISMATCH`(범위 불일치), `503 SDK_AUTH_UNAVAILABLE`(키 저장소 DB·트랜잭션 오류, fail-closed). 관리 API는 `409 PROJECT_ARCHIVED` / `SDK_CLIENT_DUPLICATE` / `SDK_CLIENT_REVOKED`를 반환합니다.
  - 키 교체는 유예 시간(1~168시간, 기본 24)동안 이전 키도 유효하고, 폐기는 즉시이며 멱등입니다. 폐기된 이름을 다시 등록하면 같은 클라이언트가 새 키와 함께 되살아나고(이전 키는 계속 무효) ACTIVE 이름은 409입니다. `sdk_keyless_requests`는 마지막 관측 후 7일이 지나면 매일 03:30에 삭제되며, 추적 상한(1만 건) 포화 시 WARN을 분당 1회만 남깁니다. 인증 중 `last_used_at`(분당 1회)·`RETIRING→REVOKED` 갱신은 조건부 UPDATE라 동시 폐기·교체를 덮어쓰지 않습니다. 인증 실패 감사는 `operator=sdk:anonymous`, 범위 불일치 감사는 `operator=sdk:<clientName>`으로 기록하며 각각 출처(범위 불일치는 클라이언트)당 분당 1건으로 제한합니다. 테스트 에이전트 경로 `/api/v1/agent/**`는 SDK 키 인증 대상이 아니며 여전히 인증 없이 열려 있습니다.
  - 관리: `SUPER_ADMIN`은 프로젝트 관리 화면의 "SDK 클라이언트" 패널에서 발급(키는 1회만 표시, "저장했습니다" 체크 필요)·교체·폐기와 "최근 24시간 키 없는 요청" 표를 사용합니다. 프로젝트 `OPERATOR`/`VIEWER`는 모니터링 화면에서 이름·상태·마지막 사용 시각만 읽기 전용으로 봅니다. 하트비트(`runtime_instances`)와 배치 실행 이력(`batch_job_executions`)에는 호출 `client_name`이 기록됩니다.
  - SDK 스타터: `daram.sdk.client-key`(환경 변수 `DARAM_SDK_CLIENT_KEY`)를 4개 HTTP 클라이언트(설정 동기화·시크릿·배치·텔레메트리) 모두에 헤더로 붙입니다. 키 미설정은 기동 시 WARN 1회, 설정 동기화·시크릿·배치 클라이언트는 401/403을 속도 제한된 ERROR 로그로, 텔레메트리도 폐기 건수를 누적해 분당 1회 ERROR 로그로 알리며 거부된 텔레메트리 배치는 재전송 없이 폐기합니다.
- **프로젝트 관리 & 2단계 영구 삭제 (`SUPER_ADMIN`, `/api/v1/admin/projects`):**
  - 생성·수정·보관(`ARCHIVED`, SDK 동작 불변)·복구. 영구 삭제는 보관 후 7일 경과, 최근 10분 내 heartbeat 인스턴스 없음, `RUNNING` 배치 없음, 프로젝트 키 정확 입력, OTP 재인증을 서버가 모두 재검사하며 `deletion-preview`로 테이블별 행 수를 미리 보여줍니다(UI 4단계 위저드). OTP는 세션별로 시도 횟수를 검증 전에 원자적으로 예약하고 5회 실패 시 세션을 무효화(423, `REAUTH_OTP_LOCKOUT` 감사)합니다. 거부는 `DELETE_PROJECT_REJECTED`로 별도 트랜잭션에 기록됩니다.
- **프로젝트 단위 위임 멤버 관리 (`OPERATOR` 위임):**
  - `POST /api/v1/projects/{projectKey}/members`는 아이디 정확 일치로만 신규 추가하고, `PUT`/`DELETE .../members/{userId}`는 기존 멤버만 대상으로 합니다. 없는 사용자·`SUPER_ADMIN`·자기 자신은 동일한 404로 응답해 열거를 막고, `OPERATOR` 권한의 부여·변경·회수는 SUPER_ADMIN 전용(운영자는 VIEWER 만 다루며 OPERATOR 대상은 403)이고, 마지막 `OPERATOR` 제거는 거부(409)합니다. 운영자의 사용자 목록은 자기 프로젝트 멤버만(계정 단위 필드 비노출) 보이며, `OPERATOR`는 `SUPER_ADMIN`·OPERATOR 멤버십을 만들거나 자기 프로젝트 밖의 권한을 부여할 수 없고 사용자+멤버십은 한 트랜잭션으로 생성됩니다.
- **감사 및 화면 접근 이력:**
  - 화면 진입마다 `page_access_logs` 기록 (IP, User-Agent, 메뉴 코드).
  - 주요 변경(설정·시크릿·계정·배치) 시 `audit_logs`에 `before_diff` / `after_diff` JSON 기록 ([AuditLogService.java](file:///Users/jes/workspace/daram-admin/daram-management-api/src/main/java/com/daram/admin/management/audit/AuditLogService.java)).

---

### 1.2. 설정 거버넌스, 시크릿 & 스냅샷 배포 파이프라인
- **3단계 계층 구조 (`External System` $\rightarrow$ `API Group` $\rightarrow$ `API Definition`):**
  - 시스템 단위의 `baseUrl`, 인증 방식(`NO_AUTH`, `API_KEY`, `BEARER`, `BASIC`, `OAUTH2_CLIENT_CREDENTIALS` — 백엔드 `AuthType` enum과 1:1) 및 연결 시크릿(`secretReference`), 기본 Resilience4j 설정을 API 단위(인증 방식·`secretRefId`·Content-Type·헤더)로 상속/오버라이드 관리 ([ApiConfigPage.tsx](file:///Users/jes/workspace/daram-admin/daram-admin-ui/src/pages/ApiConfigPage.tsx)).
- **기능 켜기/끄기(Feature Flags) & 운영 설정값(System Policies):** (콘솔 메뉴 이름은 새 이름, 괄호는 백엔드 데이터 모델명)
  - **기능 스위치(Feature Flag):** 결정론적 해시(`HashUtil.calculateUserBucket`) 기반 퍼센트 롤아웃(0~100%), 화이트리스트 사용자/그룹 타깃팅, Kill-Switch 토글 ([FeatureFlagClient.java](file:///Users/jes/workspace/daram-admin/daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/flag/FeatureFlagClient.java)).
  - **운영 설정값(System Policy):** `STRING`, `NUMBER`, `BOOLEAN`, `JSON` 타입 안전 런타임 정책 동적 조회 ([SystemPolicyClient.java](file:///Users/jes/workspace/daram-admin/daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/policy/SystemPolicyClient.java)).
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
- **설정 경계 강제 (`ConfigBoundaryVerifier`, `DaramPolicy`/`DaramPolicyCatalog`):**
  - 배포 환경에서 `daram.sdk.env-type`·`management-url`·`client-key`가 환경 변수·시스템 속성·커맨드라인·외부 파일에서 왔는지 기동 시 검사하고(OFF/WARN/STRICT, STRICT는 기동 실패), 정책은 `DaramPolicy<T>`로 코드에 한 번 선언해 `SystemPolicyClient.get(policy)`로 읽습니다. 다람 스냅샷 대비 누락은 `PolicyReconciler`가 로그로만 알립니다. 운영 기준은 [05. 설정 경계 기준](file:///Users/jes/workspace/daram-admin/docs/05-configuration-boundary.md)을 참고하세요.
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
| [V6__project_rbac.sql](file:///Users/jes/workspace/daram-admin/daram-management-api/src/main/resources/db/migration/V6__project_rbac.sql) | `projects.status/archived_at/archived_by`(ACTIVE/ARCHIVED), `users.last_otp_code/last_otp_at`(OTP 재사용 방지), `project_members`(project_key+user_id 유니크, `project_role` OPERATOR/VIEWER, FK ON DELETE CASCADE), 기존 비-SUPER_ADMIN 사용자 전 프로젝트 이관, `PROJECT_MANAGEMENT` 메뉴(id=13), 감사 로그 메뉴 SUPER_ADMIN 전용화, 사용자 관리 메뉴에 멤버 API 패턴 추가 |
| [V7__draft_requested_by.sql](file:///Users/jes/workspace/daram-admin/daram-management-api/src/main/resources/db/migration/V7__draft_requested_by.sql) | `configuration_drafts.requested_by` 추가 (4-eyes 승인 요청자, 작성자와 별도로 승인 자격 판정) |
| [V8__sdk_clients.sql](file:///Users/jes/workspace/daram-admin/daram-management-api/src/main/resources/db/migration/V8__sdk_clients.sql) | `sdk_clients`(프로젝트·환경·클라이언트 이름, `ACTIVE`/`REVOKED`), `sdk_client_keys`(prefix, SHA-256 해시, `ACTIVE`/`RETIRING`/`REVOKED`, 만료·마지막 사용 시각), `sdk_keyless_requests`(키 없는 요청 집계), `runtime_instances.client_name`, `batch_job_executions.client_name` |
| *(SDK 서비스 측 자동 생성)* | `daram_outbox_events` ([JdbcOutboxStore.java](file:///Users/jes/workspace/daram-admin/daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/outbox/JdbcOutboxStore.java)가 서비스 DB에 생성) |

---

## 3. Management API 주요 엔드포인트 (`:8080`)

| 영역 | Base Path | 주요 엔드포인트 & 역할 | 인증/인가 |
| :--- | :--- | :--- | :--- |
| **인증 / 사용자** | `/api/v1/auth` | `POST /login/step1`, `POST /login/step2` (OTP), `GET /session`, `POST /logout`, `POST /page-access`, `GET/POST /users`, `POST /users/{id}/unlock`, `DELETE /users/{id}`, `POST /users/{id}/reset-password`, `GET /groups`, `GET /page-access-logs` | `login/*`, `session` 공개 / 나머지는 세션 + RBAC |
| **프로젝트** | `/api/v1/projects` | `GET /`(멤버십 필터), `GET /{projectKey}`, `GET/POST /{projectKey}/members`, `GET /{projectKey}/members/lookup?username=`, `PUT/DELETE /{projectKey}/members/{userId}` | 세션 + 프로젝트 역할(멤버 API는 `OPERATOR`/`SUPER_ADMIN`) |
| **프로젝트 관리** | `/api/v1/admin/projects` | `GET /`, `POST /`, `PUT /{projectKey}`, `POST /{projectKey}/archive`, `POST /{projectKey}/restore`, `GET /{projectKey}/deletion-preview`, `DELETE /{projectKey}` (OTP 재인증) | `SUPER_ADMIN` 전용 |
| **설정 / 스냅샷** | `/api/v1/configs/{projectKey}/{envType}` | `GET/POST /draft`, `POST /validate`, `POST /request-approval`, `POST /approve`, `POST /reject`, `POST /publish`, `POST /rollback/{targetVersion}`, `GET /snapshots`, `GET /snapshots/latest` | 세션 + RBAC |
| **시크릿** | `/api/v1/secrets/{projectKey}/{envType}` | `GET /`, `POST /` (등록/키 회전), `DELETE /{refId}` | 세션 + RBAC |
| **모니터링 / 감사** | `/api/v1/monitoring`, `/api/v1/audit-logs` | `GET /monitoring/summary`, `/records`, `/records/{id}/payload`, `GET /audit-logs` | 세션 + RBAC |
| **정기 작업(배치 거버넌스)** | `/api/v1/batches` | `GET/POST /{proj}/{env}`, `PUT/DELETE /{proj}/{env}/{jobKey}`, `PATCH .../toggle`, `POST .../trigger`, `POST .../executions/{execId}/stop`, `GET .../executions`, `GET /cron-preview` | 세션 + RBAC |
| **SDK 클라이언트 관리** | `/api/v1/admin/projects/{projectKey}/sdk-clients` | `GET /` (`{clients, keyless}`), `POST /` (등록 + 첫 키 발급, 201, 응답에 `rawKey` 1회), `POST /{id}/rotate` (`graceHours`), `POST /{id}/revoke`. 감사 액션 `SDK_CLIENT_CREATE`, `SDK_KEY_ROTATE`, `SDK_CLIENT_REVOKE` | `SUPER_ADMIN` 전용 |
| **SDK 클라이언트 조회 (멤버)** | `/api/v1/projects/{projectKey}/sdk-clients` | `GET /` (이름·상태·마지막 사용 시각만, 읽기 전용) | 세션 + 프로젝트 역할 |
| **SDK 동기화** | `/api/v1/sync`, `/api/v1/sync/batch`, `/api/v1/telemetry` | `GET /sync/snapshot`, `/sync/version`, `POST /sync/heartbeat`, `GET /sync/secret/{refId}`, `POST /sync/batch/register`, `GET /sync/batch/configs`, `POST /sync/batch/commands/claim`, `/executions/report`, `/locks/acquire`, `/locks/release`, `POST /telemetry/ingest` | SDK 클라이언트 키(`X-Daram-Client-Key`) — 세션 인증 제외 경로(`PUBLIC_PATHS`)이며 `SdkClientAuthFilter`가 인증, 키의 프로젝트·환경 범위 강제 |
