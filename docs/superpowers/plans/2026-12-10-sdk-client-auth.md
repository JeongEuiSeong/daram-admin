# SDK 클라이언트 인증 + 4-eyes 보강 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** SDK가 호출하는 모든 경로(`/api/v1/sync/**`, `/api/v1/telemetry/**`)에 서비스별 API 키 인증과 프로젝트·환경 범위 격리를 적용하고, 4-eyes 승인에서 "작성자 ≠ 요청자 ≠ 승인자"를 보장한다.

**Architecture:**
- Spring Security 필터 체인에 `SdkClientAuthFilter`를 추가한다. 이 필터는 SDK 경로에서만 키를 검증하고, 성공하면 요청 속성에 `SdkPrincipal`을 넣는다.
- 범위 검사는 공통 헬퍼 `SdkScopeGuard`가 맡고, 컨트롤러와 서비스가 이를 호출한다.
- 키 저장은 `sdk_clients`·`sdk_client_keys`(SHA-256 해시)에, 키 없는 요청의 집계는 `sdk_keyless_requests`에 한다.
- 관리 API는 기존 `/api/v1/admin/**` 규칙(SUPER_ADMIN 전용)을 그대로 따른다.

**Tech Stack:** Spring Boot 3.3 / Java 17, Spring Security, JPA, Flyway, H2(PostgreSQL 모드) 테스트, React/Vite/TS, SDK는 Spring `RestClient`.

**Spec:**
- [docs/superpowers/specs/2026-12-10-sdk-client-auth-design.md](../specs/2026-12-10-sdk-client-auth-design.md)
- 4-eyes 보강은 짧은 설계로, 사용자가 2026-12-10 승인했다. 내용은 다음과 같다.
  - 승인 요청 시 작성자(`createdBy`)를 덮어쓰지 않고 `requestedBy`에 따로 기록한다.
  - 마지막 수정자(`createdBy`)와 요청자(`requestedBy`) 모두 승인·반려할 수 없다.
  - 반려는 `PENDING_APPROVAL` 상태에서만 할 수 있다.

## Global Constraints

- 빌드:
  - `export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home`
  - 테스트: `./mvnw -q -pl daram-management-api -am test` / `./mvnw -q -pl daram-sdk-spring-boot-starter -am test`
  - UI: `npm --prefix daram-admin-ui run build`
- 마이그레이션:
  - 4-eyes는 `V7__draft_requested_by.sql`, SDK는 `V8__sdk_clients.sql`이다. spec의 "V7"은 V8로 바뀐다.
  - `ddl-auto=validate`를 유지한다.
- 키 형식과 저장:
  - 형식은 `dk_<prefix 8자>_<secret 32자>`이며 영숫자, `SecureRandom`으로 만든다.
  - DB에는 `key_prefix`와 `key_hash`(= SHA-256(전체 키) 소문자 hex)만 저장한다.
  - 비교는 `MessageDigest.isEqual`로 한다.
- 헤더:
  - `X-Daram-Client-Key`를 우선한다. 없으면 `Authorization: Bearer <key>`를 본다.
  - 빈 문자열이나 공백 헤더는 "키 없음"으로 취급한다.
- 클라이언트 이름은 `^[a-z0-9-]{3,48}$`이고, `(project_key, env_type, client_name)`은 UNIQUE다.
- 모드:
  - `daram.sdk-auth.mode`는 `PERMISSIVE` | `ENFORCE`이고 기본값은 `PERMISSIVE`다.
  - 그 밖의 값이면 기동에 실패한다.
- 상태 코드:

| 상황 | 결과 |
|---|---|
| 잘못된·폐기된·만료된 키 | 401 `SDK_AUTH_INVALID` |
| ENFORCE에서 키 없음 | 401 `SDK_AUTH_REQUIRED` |
| 범위 불일치 | 403 `SDK_SCOPE_MISMATCH` |
| 범위 밖 secret | 404 |
| 키 저장소(DB) 조회 실패 | 503 `SDK_AUTH_UNAVAILABLE` |

- 교체 유예:
  - 기본 24시간, 허용 범위는 1~168시간이다.
  - 만료 판정은 `now >= expires_at`이면 만료다.
- `last_used_at` 갱신은 키·클라이언트별 1분에 1회다. 인증 실패와 범위 불일치 감사 로그는 출처별 1분에 1건이다.
- 감사:
  - 액션은 `SDK_CLIENT_CREATE`, `SDK_KEY_ROTATE`, `SDK_CLIENT_REVOKE`, `SDK_AUTH_FAILED`, `SDK_SCOPE_MISMATCH`다.
  - 감사 로그의 `operator`는 `sdk:<clientName>`, 식별하지 못하면 `sdk:anonymous`다.
- 키 원문은 발급과 교체 응답에서 한 번만 내보낸다. 로그, 예외 메시지, 감사 로그, toString 어디에도 원문이 나오지 않아야 한다.
- 키 발급·교체·폐기는 SUPER_ADMIN만 할 수 있다. ARCHIVED 프로젝트에서 등록·교체를 시도하면 409 `PROJECT_ARCHIVED`다.
- 커밋 메시지는 빈 줄 + `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`으로 끝낸다.
- AGENTS.md 규칙:
  - PORTFOLIO.md를 갱신한다(Task 8).
  - 8080·3000·8081 서버는 사용자가 요청할 때만 띄운다.
  - 응답은 한국어로 한다.

## Review Focus

1. `X-Daram-Client-Key: ""`(빈 헤더)는 "키 없음"으로 처리돼야 한다. PERMISSIVE에서는 통과, ENFORCE에서는 401이다. → Task 3 테스트 `blankHeaderIsTreatedAsMissing`
2. 키 원문이 로그에 남지 않아야 한다. 인증 실패 로그, 예외 메시지, 감사 detail 모두 해당한다. → Task 3 `rawKeyNeverLogged`(OutputCapture), Task 6 `clientKeyNotLogged`
3. 텔레메트리 항목 중 projectKey가 null인 것은 principal 값으로 채워져 저장돼야 한다. 다른 값이 섞인 배치는 통째로 403이다. → Task 4 `telemetryNullFilledMixedRejected`
4. 같은 클라이언트를 동시에 두 번 교체해도 ACTIVE 키는 정확히 1개여야 한다(클라이언트 행 PESSIMISTIC_WRITE). → Task 2 `concurrentRotateLeavesOneActive`
5. 유예 경계: `now == expires_at`이면 기존 키는 401이어야 한다. → Task 2 `retiringKeyExpiresAtBoundary`

---

### Task 1: 4-eyes 보강 (작성자·요청자 분리)

**Files:**
- Create: `daram-management-api/src/main/resources/db/migration/V7__draft_requested_by.sql`. 내용: `ALTER TABLE configuration_drafts ADD COLUMN requested_by VARCHAR(64);`
- Modify:
  - `daram-management-api/src/main/java/com/daram/admin/management/domain/ConfigurationDraftEntity.java`: 필드 `requestedBy`를 추가한다(`@Column(name="requested_by")`).
  - `.../service/ApprovalService.java`: `requestApproval`, `reject`, `assertCanDecide`.
  - `.../service/DraftService.java`: `saveOrUpdateDraft`에서 `requestedBy=null`로 초기화한다.
  - `daram-admin-ui/src/types/index.ts`: draft 타입에 `requestedBy?: string | null`을 추가한다.
  - `daram-admin-ui/src/pages/DraftPublishPage.tsx`: 승인·반려 비활성 조건과 "요청자" 표시.
- Test: `daram-management-api/src/test/java/com/daram/admin/management/service/ApprovalServiceRoleTest.java`

**Interfaces:** Produces `ConfigurationDraftEntity.getRequestedBy(): String`.

- [ ] **Step 1: 실패하는 테스트를 작성한다.** `ApprovalServiceRoleTest`에 추가한다. 기존 setUp 패턴(op1, op2, admin 등)을 재사용한다.
  - `requestApprovalKeepsAuthor`: op1이 저장하고, op2가 요청한다. `createdBy=="op1"`, `requestedBy=="op2"`.
  - `authorCannotApproveAfterOtherRequested`: op1이 작성하고, op2가 요청한다. op1이 approve하면 `SecurityException`.
  - `requesterCannotApprove`: op1이 작성하고, op2가 요청한다. op2가 approve하면 `SecurityException`. op3(OPERATOR)는 approve에 성공한다.
  - `superAdminAuthorCannotApprove`: admin이 작성하고, op1이 요청한다. admin이 approve하면 `SecurityException`.
  - `rejectRequiresPending`: VALIDATED 상태에서 reject하면 `IllegalStateException`.
  - `resaveClearsRequestedBy`: 요청한 뒤 재저장하면 `requestedBy==null`이고 status는 DRAFT.
- [ ] **Step 2: 실행해서 실패를 확인한다.** `./mvnw -q -pl daram-management-api -am test -Dtest=ApprovalServiceRoleTest`
- [ ] **Step 3: 구현한다.**
  - `requestApproval`은 `draft.setRequestedBy(requester)`만 하고 `createdBy`는 건드리지 않는다.
  - `assertCanDecide`는 approver가 `createdBy` 또는 `requestedBy`와 같으면(대소문자 무시) `SecurityException`을 던진다. SUPER_ADMIN도 예외가 아니다.
  - `reject`는 상태가 `PENDING_APPROVAL`이 아니면 `IllegalStateException`을 던진다(approve와 같은 메시지 형식).
- [ ] **Step 4: UI를 고친다.**
  - `isRequester`를 `draft.createdBy === currentUsername || draft.requestedBy === currentUsername`로 바꾼다.
  - 작성자 옆에 `요청자: <b>{draft.requestedBy}</b>`를 표시한다(값이 있을 때만).
  - 툴팁 문구는 "작성자 또는 승인 요청자는 승인·반려할 수 없습니다"다.
- [ ] **Step 5: 확인한다.** management-api 전체 테스트와 UI 빌드가 통과해야 한다. 기존 `ApprovalRuleTest`를 포함한다.
- [ ] **Step 6: 커밋한다.** `fix(approval): keep draft author on request, forbid author and requester from deciding, reject only when pending`

### Task 2: SDK 클라이언트·키 모델과 키 서비스

**Files:**
- Create: `.../resources/db/migration/V8__sdk_clients.sql`. 내용은 spec 4.1과 같고, 추가로 다음을 넣는다.

```
sdk_keyless_requests(id IDENTITY PK, project_key VARCHAR(64) NOT NULL, env_type VARCHAR(32) NOT NULL,
  instance_id VARCHAR(128) NOT NULL DEFAULT '', path_group VARCHAR(32) NOT NULL,
  first_seen_at TIMESTAMP NOT NULL, last_seen_at TIMESTAMP NOT NULL, hit_count BIGINT NOT NULL DEFAULT 0,
  UNIQUE(project_key, env_type, instance_id, path_group))
ALTER TABLE runtime_instances ADD COLUMN client_name VARCHAR(48);
ALTER TABLE batch_job_executions ADD COLUMN client_name VARCHAR(48);
```

  - `sdk_clients.client_name`은 VARCHAR(48)이다.
  - FK는 `projects(project_key)`에 `ON DELETE CASCADE`, `sdk_client_keys.client_id`는 `sdk_clients(id)`에 `ON DELETE CASCADE`다.
- Create (패키지 `com.daram.admin.management.sdkauth`):
  - `SdkClientEntity`, `SdkClientKeyEntity`, `SdkKeylessRequestEntity`
  - `SdkClientRepository`(`findByIdForUpdate` PESSIMISTIC_WRITE 포함), `SdkClientKeyRepository`(`findByKeyPrefix`), `SdkKeylessRequestRepository`
  - `SdkClientStatus {ACTIVE, REVOKED}`, `SdkKeyStatus {ACTIVE, RETIRING, REVOKED}`
  - `SdkPrincipal`(record: `Long clientId, String clientName, String projectKey, EnvironmentType envType`)
  - `IssuedKey`(record: `Long clientId, String clientName, String keyPrefix, String rawKey`). `toString()`은 rawKey를 `***`로 가린다.
  - `SdkKeyService`
- Modify: `domain/RuntimeInstanceEntity.java`, `domain/BatchJobExecutionEntity.java`에 `clientName` 필드를 추가한다.
- Test: `daram-management-api/src/test/java/com/daram/admin/management/sdkauth/SdkKeyServiceTest.java`

**Interfaces (Produces):**
- `IssuedKey SdkKeyService.createClient(String projectKey, EnvironmentType envType, String clientName, String actor)`
  - 이름 형식이 틀리면 `IllegalArgumentException`, 중복이면 `IllegalStateException`이다.
- `IssuedKey SdkKeyService.rotate(Long clientId, int graceHours, String actor)`
  - 1~168 범위 밖이면 `IllegalArgumentException`, REVOKED 클라이언트면 `IllegalStateException`이다.
- `void SdkKeyService.revoke(Long clientId, String actor)`
- `Optional<SdkPrincipal> SdkKeyService.authenticate(String rawKey)`
  - 형식 불량, 미존재, 폐기, 만료면 empty다. 만료된 RETIRING 키는 이 시점에 REVOKED로 바꾼다.
  - 성공하면 `last_used_at`을 1분 단위로 갱신한다.
- `Clock`은 기존 Clock 빈을 주입받는다.
- 감사 로그(`SDK_CLIENT_CREATE`, `SDK_KEY_ROTATE`, `SDK_CLIENT_REVOKE`)는 이 서비스가 남긴다. detail에는 clientName과 keyPrefix만 넣는다.

- [ ] **Step 1: 실패하는 테스트를 작성한다.** `SdkKeyServiceTest`(`@SpringBootTest` + `@Transactional`, 고정 Clock).
  - `createReturnsRawKeyOnceAndStoresHashOnly`
    - `rawKey`가 `^dk_[A-Za-z0-9]{8}_[A-Za-z0-9]{32}$`와 일치한다.
    - DB `key_hash`가 SHA-256(rawKey) hex와 같다.
    - 어떤 컬럼에도 rawKey가 들어 있지 않다.
  - `invalidClientNameRejected`: 입력은 `"AB"`, `"has space"`, 49자 이름이다.
  - `duplicateClientNameRejected`
  - `authenticateValidKeyReturnsPrincipal`
  - `wrongSecretSamePrefixFails`
  - `rotateKeepsOldKeyDuringGrace`
  - `retiringKeyExpiresAtBoundary`: Clock을 `expires_at`으로 맞추면 empty이고, 상태는 REVOKED다.
  - `revokeInvalidatesAllKeys`
  - `graceOutOfRangeRejected`: 0과 169.
  - `concurrentRotateLeavesOneActive`: `@Transactional(NOT_SUPPORTED)` 상태에서 스레드 2개로 rotate한 뒤 ACTIVE 키가 1개다. finally에서 정리한다.
- [ ] **Step 2: 실패를 확인한다.** `-Dtest=SdkKeyServiceTest`
- [ ] **Step 3: 구현한다.** rotate와 revoke는 `findByIdForUpdate`로 클라이언트 행을 잠근 뒤 처리한다.
- [ ] **Step 4: 통과를 확인한다.** 전체 management-api 테스트로 확인한다. `ddl validate`와 Flyway V8 적용도 이것으로 함께 확인된다.
- [ ] **Step 5: 커밋한다.** `feat(sdk-auth): sdk client and key model with hashed keys, rotation grace and revocation`

### Task 3: 인증 필터와 전환 모드

**Files:**
- Create:
  - `sdkauth/SdkAuthProperties.java`: `@ConfigurationProperties("daram.sdk-auth")`, `mode: SdkAuthMode`. 잘못된 값은 바인딩 실패로 기동에 실패한다.
  - `sdkauth/SdkAuthMode.java`
  - `sdkauth/SdkClientAuthFilter.java`
  - `sdkauth/SdkKeylessRecorder.java`
  - `sdkauth/SdkAuthAuditThrottle.java`
- Modify:
  - `security/SecurityConfig.java`: 필터를 등록한다(`addFilterBefore(..., UsernamePasswordAuthenticationFilter.class)`). 적용 경로는 `/api/v1/sync/**`와 `/api/v1/telemetry/**`다.
  - `application.yml`: `daram.sdk-auth.mode: PERMISSIVE`를 넣는다. 테스트 yml도 PERMISSIVE다.
- Test:
  - `sdkauth/SdkClientAuthFilterTest.java`(MockMvc)
  - `sdkauth/SdkEndpointAuthCoverageTest.java`

**Interfaces:**
- Produces:
  - 요청 속성 키 `SdkClientAuthFilter.PRINCIPAL_ATTR = "daram.sdkPrincipal"`. 값은 `SdkPrincipal`, 키가 없으면 null이다.
  - `static Optional<SdkPrincipal> SdkClientAuthFilter.principal(HttpServletRequest)`
- Produces: `SdkKeylessRecorder.record(String projectKey, EnvironmentType envType, String instanceId, String pathGroup)`.
  - upsert 방식이고, 같은 키는 1분에 1회만 DB에 쓴다(메모리 타임스탬프 캐시).
  - `pathGroup`은 `snapshot|version|heartbeat|secret|batch|telemetry`다.
  - project·env를 알 수 없으면 `"unknown"`과 `DEV`로 기록하지 않고 건너뛴다.
- Consumes: Task 2의 `SdkKeyService.authenticate`.

- [ ] **Step 1: 실패하는 테스트를 작성한다.** `SdkClientAuthFilterTest`. 모드는 `@TestPropertySource`로 바꾸거나 테스트 클래스를 둘로 나눈다.
  - PERMISSIVE:
    - `noKeyPasses`: GET `/api/v1/sync/version?projectKey=sample-service&envType=DEV`가 200이고 `sdk_keyless_requests`에 1행이 생긴다.
    - `invalidKeyIs401`: `X-Daram-Client-Key: dk_xxxxxxxx_...`(존재하지 않는 키)면 401, 바디 code는 `SDK_AUTH_INVALID`다.
    - `bearerHeaderAccepted`
    - `blankHeaderIsTreatedAsMissing`
  - ENFORCE:
    - `noKeyIs401Required`
    - `validKeyPasses`
    - `revokedKeyIs401`
  - `rawKeyNeverLogged`: 잘못된 키로 요청한 뒤, `OutputCaptureExtension`의 출력과 `audit_logs`에 원문 secret 부분이 없다.
  - `keyStoreFailureIs503`: `SdkKeyService`를 `@MockBean`으로 두고 `DataAccessResourceFailureException`을 던지면 503 `SDK_AUTH_UNAVAILABLE`이다.
  - `adminPathsUnaffected`: `/api/v1/projects`에는 필터가 관여하지 않는다(기존 세션 규칙 그대로).
- [ ] **Step 2: 커버리지 테스트를 작성한다.** `SdkEndpointAuthCoverageTest`(ENFORCE).
  - `RequestMappingHandlerMapping`에서 패턴이 `/api/v1/sync/` 또는 `/api/v1/telemetry/`로 시작하는 핸들러를 모두 열거한다.
  - 각 핸들러를 키 없이 호출해 401인지 확인한다. 경로 변수는 `x`로 채우고, POST 바디는 `{}`다.
  - 핸들러 수가 0이면 실패한다.
- [ ] **Step 3: 실패를 확인한다.**
- [ ] **Step 4: 구현한다.**
  - 필터는 키가 있으면 authenticate를 호출한다. empty면 401을 응답하고 감사 로그(throttle)를 남긴다. 성공하면 속성을 넣는다.
  - 키가 없고 ENFORCE면 401이다. PERMISSIVE면 WARN 로그(경로와 원격 IP만)를 남기고 통과시킨다. keyless 기록은 Task 4의 컨트롤러가 project·env를 안 뒤에 `SdkScopeGuard`가 맡는다.
  - 에러 응답 바디는 `{"code": "...", "message": "..."}` JSON이다.
- [ ] **Step 5: 전체 테스트를 통과시킨다.**
- [ ] **Step 6: 커밋한다.** `feat(sdk-auth): client key filter for sdk paths with permissive/enforce modes`

### Task 4: SDK 경로 범위 강제

**Files:**
- Create: `sdkauth/SdkScopeGuard.java`
- Modify:
  - `controller/RuntimeSyncController.java`: snapshot, version, heartbeat, secret.
  - `controller/BatchSyncController.java`
  - `service/BatchGovernanceService.java`: register, claim, report, locks.
  - `controller/TelemetryIngestionController.java`
  - `secret/DbEnvelopeSecretProvider.java`: `resolveSecret(String projectKey, EnvironmentType envType, String refId)`를 추가한다. 기존 범위 없는 `resolveSecret(refId)`는 SDK 경로에서 더는 쓰지 않는다. 다른 호출부가 없으면 삭제한다.
- Test: `sdkauth/SdkScopeIsolationTest.java`

**Interfaces:**
- Produces: `SdkScopeGuard`(@Component)
  - `Scope resolve(HttpServletRequest req, String requestedProjectKey, EnvironmentType requestedEnv, String instanceId, String pathGroup)`
    - principal이 있으면: 요청 값이 null이나 공백이면 principal 값으로 채운다. 값이 다르면 `SdkScopeMismatchException`(→ 403 `SDK_SCOPE_MISMATCH`, 감사 throttle)을 던진다.
    - principal이 없으면(PERMISSIVE): 요청 값을 그대로 쓰고 `SdkKeylessRecorder.record`를 호출한다.
    - 반환 타입은 `record Scope(String projectKey, EnvironmentType envType, String clientName /* nullable */)`다.
  - `void assertLockKey(HttpServletRequest req, String lockKey)`: principal이 있을 때만 검사한다. lockKey가 `principal.projectKey + ":" + principal.envType + ":"`로 시작하지 않으면 403이다.
- `SdkScopeMismatchException` → 403 매핑은 `@RestControllerAdvice`에서 SDK 컨트롤러로만 한정한다.

- [ ] **Step 1: 실패하는 테스트를 작성한다.** `SdkScopeIsolationTest`(PERMISSIVE 모드).
  - 준비: 프로젝트 pa·pb를 만들고, 각각 DEV 클라이언트 키 kA·kB를 발급한다. pb에 시크릿 refId `rB`와 스냅샷을 만든다.
  - `snapshotOtherProject403`, `versionOtherProject403`, `configsOtherProject403`
  - `secretOtherProject404`: kA로 `/sync/secret/rB`를 호출하면 404이고 평문이 없다. kB로 호출하면 200이다.
  - `heartbeatOtherProject403`
  - `heartbeatHijackOtherInstance403`: pb 소속 instanceId로 kA가 보내면 403이고 행은 그대로다.
  - `heartbeatRecordsClientName`
  - `registerOtherProject403`, `claimOtherProject403`
  - `reportOtherProjectExecution403`: pb 소유 executionId로 kA가 보고하면 403이다.
  - `reportRecordsClientName`
  - `lockOtherPrefix403`: kA로 `pb:DEV:job`이면 403, `pa:DEV:job`이면 200이다.
  - `nullProjectFilledFromPrincipal`: heartbeat projectKey가 null이면 pa로 저장된다.
  - `telemetryNullFilledMixedRejected`
    - 항목 [pa, null]은 저장되고, null 항목은 pa로 저장된다.
    - [pa, pb]는 403이고 아무것도 저장되지 않는다.
  - `keylessStillWorksInPermissive`: 키 없이 pa snapshot을 요청하면 200이고 keyless 행이 생긴다.
  - `archivedProjectSdkStillWorks`: pa를 ARCHIVED로 바꿔도 kA로 snapshot을 받으면 200이다.
- [ ] **Step 2: 실패를 확인한다.**
- [ ] **Step 3: 구현한다.**
  - 각 엔드포인트 진입부에서 `resolve`를 호출하고, 반환된 Scope로 조회·저장한다.
  - heartbeat와 report는 기존 행의 project·env가 Scope와 다르면 403이다.
  - 서비스 메서드 시그니처에 Scope를 넘기는 방식은 구현자가 고른다.
- [ ] **Step 4: 전체 테스트를 통과시킨다.** 기존 `BatchGovernanceServiceTest`를 포함한다.
- [ ] **Step 5: 커밋한다.** `feat(sdk-auth): enforce project/env scope on all sdk endpoints`

### Task 5: 관리 API와 프로젝트 삭제 연동

**Files:**
- Create:
  - `controller/SdkClientAdminController.java`(`/api/v1/admin/projects/{projectKey}/sdk-clients`)
  - `controller/SdkClientViewController.java`(`GET /api/v1/projects/{projectKey}/sdk-clients`, 프로젝트 범위 조회, VIEWER 이상)
  - `dto/SdkClientDto.java`
- Modify:
  - `service/ProjectAdminService.java`: 삭제 순서와 미리보기에 `sdk_keyless_requests`(project_key), `sdk_client_keys`(client_id IN …), `sdk_clients`를 추가한다. 위치는 `project_members` 앞이다.
  - `HandlerProjectScopeCoverageTest`에 필요한 분류를 반영한다.
- Test: `controller/SdkClientAdminControllerTest.java`

**Interfaces:**
- Admin(SUPER_ADMIN):

| 메서드·경로 | 요청 | 응답 |
|---|---|---|
| `GET` | | `[{id, envType, clientName, status, keys:[{keyPrefix, status, expiresAt, lastUsedAt}], lastUsedAt, createdAt}]` + `keyless:[{envType, instanceId, pathGroup, lastSeenAt, hitCount}]`(최근 24시간) |
| `POST` | `{envType, clientName}` | `201 {clientId, clientName, keyPrefix, rawKey}` |
| `POST /{clientId}/rotate` | `{graceHours?}`(기본 24) | `{…, rawKey}` |
| `POST /{clientId}/revoke` | | `{success:true}` |

  - 다른 프로젝트의 clientId면 404다.
  - ARCHIVED 프로젝트에서 POST(생성)와 rotate는 409 `PROJECT_ARCHIVED`다. 서비스에서 검사한다. GET과 revoke는 허용한다.
- View(멤버): `[{envType, clientName, status, lastUsedAt}]`만 돌려준다. 키 정보는 없다.

- [ ] **Step 1: 실패하는 테스트를 작성한다.** `SessionFixtures.loginAs`를 사용한다.
  - `superAdminCreatesClientAndGetsRawKeyOnce`: GET 응답에 rawKey가 없다.
  - `operatorAndViewerForbiddenOnAdmin`: 403.
  - `viewerSeesReadOnlyList`: 키 필드가 없다.
  - `otherProjectClientId404`
  - `archivedCreateAndRotate409ButRevokeOk`
  - `rotateGraceDefault24h`
  - `keylessSummaryListed`
  - `projectPermanentDeleteRemovesSdkRows`: 기존 `ProjectAdminServiceTest`의 삭제 시나리오를 확장한다. 미리보기 rowCounts에 세 테이블이 있고, 삭제 후 0행이다.
- [ ] **Step 2: 실패 확인 → 구현 → 전체 테스트 통과**
- [ ] **Step 3: 커밋한다.** `feat(sdk-auth): super-admin sdk client management api and member read-only view`

### Task 6: SDK 스타터

**Files:**
- Modify:
  - `daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/config/DaramSdkProperties.java`: `clientKey`를 추가한다(`daram.sdk.client-key`, 환경 변수 `DARAM_SDK_CLIENT_KEY`로 바인딩). getter는 있되, Lombok `@ToString` 등 로그 출력에서 제외한다.
  - `ConfigurationSyncClient`, `SdkSecretResolver`, `DaramBatchClient`, `HttpTelemetryPublisher`: `RestClient.builder()`를 공통 팩토리로 바꾼다.
  - `DaramAutoConfiguration`: 팩토리 빈.
- Create: `.../sdk/config/DaramRestClientFactory.java`
  - `RestClient create(DaramSdkProperties p)`: baseUrl과 `X-Daram-Client-Key` 기본 헤더를 넣는다. 키가 공백이면 헤더를 생략한다.
  - 키가 없으면 기동 시 WARN을 한 번 남긴다: `daram.sdk.client-key 미설정: 관리 서버가 ENFORCE 모드면 연동이 거부됩니다`.
- Modify: `HttpTelemetryPublisher`가 401·403을 받으면 해당 배치를 버리고 ERROR 로그(건수와 상태 코드)를 남긴다. 재시도 큐에 다시 넣지 않는다.
- Test: `daram-sdk-spring-boot-starter/src/test/java/com/daram/admin/sdk/config/DaramRestClientFactoryTest.java`. `MockRestServiceServer` 또는 JDK `HttpServer`를 쓴다.

- [ ] **Step 1: 실패하는 테스트를 작성한다.**
  - `headerAddedWhenKeySet`
  - `headerOmittedWhenBlank`
  - `allFourClientsSendHeader`: 네 클라이언트가 모두 팩토리를 쓰는지 각 호출로 확인한다.
  - `telemetryDroppedOn403`: 재전송이 없어야 한다.
  - `clientKeyNotLogged`: OutputCapture에 키 문자열이 없다.
- [ ] **Step 2: 실패 확인 → 구현 → `./mvnw -q -pl daram-sdk-spring-boot-starter -am test` 통과**
- [ ] **Step 3: 확인한다.**
  - `./mvnw -q install`로 로컬 저장소에 SNAPSHOT을 설치한다.
  - `../ysg-batch`, `../ysg-batch-households`, `../ysg-batch-station-price`, `sample-receiver-service`가 `./mvnw -q -DskipTests package`(또는 각 저장소의 빌드 명령)로 컴파일되는지 확인한다. 다른 저장소는 수정하지 않는다.
- [ ] **Step 4: 커밋한다.** `feat(sdk): send client key header from all sdk http clients; drop telemetry batches on auth rejection`

### Task 7: 관리 UI

**Files:**
- Modify:
  - `daram-admin-ui/src/api/client.ts`: `fetchSdkClients`, `createSdkClient`, `rotateSdkClientKey`, `revokeSdkClient`, `fetchProjectSdkClients`를 추가한다.
  - `daram-admin-ui/src/types/index.ts`
  - `daram-admin-ui/src/pages/ProjectManagementPage.tsx`: 프로젝트 행에서 여는 "SDK 클라이언트" 패널(또는 탭)이다.
  - `daram-admin-ui/src/pages/MonitoringPage.tsx`: 멤버용 읽기 전용 "SDK 클라이언트" 섹션.
- Create:
  - `daram-admin-ui/src/components/SdkClientPanel.tsx`
  - `daram-admin-ui/src/components/IssuedKeyModal.tsx`

**Interfaces:** Task 5의 엔드포인트를 그대로 쓴다.

- [ ] **Step 1: 구현한다.**
  - 클라이언트 목록: env, 이름, 상태, 키 prefix와 상태, 마지막 사용 시각. "최근 24시간 키 없는 요청" 표도 함께 보여준다.
  - 등록 폼: env 선택과 이름 입력. 이름은 `^[a-z0-9-]{3,48}$`로 클라이언트에서도 검증한다.
  - `IssuedKeyModal`
    - 원문 키, 복사 버튼, 경고 문구 "이 창을 닫으면 키를 다시 볼 수 없습니다. 서비스의 DARAM_SDK_CLIENT_KEY에 지금 저장하세요."를 둔다.
    - 닫기 전에 "저장했습니다" 체크박스를 확인해야 한다.
    - 닫으면 키를 state에서 지운다.
  - 교체: 유예 시간 입력(1~168, 기본 24)과 확인 대화상자.
  - 폐기: 클라이언트 이름을 입력해야 하는 확인 대화상자. 문구는 "즉시 모든 키가 무효화됩니다".
  - ARCHIVED 프로젝트에서는 등록·교체 버튼을 비활성화한다.
  - MonitoringPage 섹션은 이름, env, 상태, 마지막 사용 시각만 보여준다.
- [ ] **Step 2: 확인한다.** `npm --prefix daram-admin-ui run build`가 깨끗해야 한다. dev 서버는 띄우지 않는다.
- [ ] **Step 3: 커밋한다.** `feat(ui): sdk client management panel with one-time key display and member read-only view`

### Task 8: 문서와 최종 검증

**Files:**
- Modify:
  - `PORTFOLIO.md`: 기능 목록, 심층 분석(4요소), ADR(API 키 vs ServiceAccount vs mTLS, SHA-256 vs bcrypt, PERMISSIVE→ENFORCE 전환), QA 테스트 수. 3.2.1의 "SDK 경로 미인증" 단서를 제거한다. 4-eyes 서술은 작성자·요청자 분리로 갱신한다.
  - `docs/02-features-and-architecture.md`: V7·V8, SDK 인증 흐름, 엔드포인트.
  - `docs/03-getting-started-and-usage.md`: 서비스에 키를 넣는 방법(k8s Secret 예시, 키 값은 플레이스홀더), 전환 절차(spec 5장).
  - `docs/README.md`, README: 테스트 수.
  - spec의 "V7" 표기를 V8로 고친다.

- [ ] **Step 1: 전체 빌드를 확인한다.** `./mvnw -q install`과 UI 빌드를 돌리고, surefire로 모듈별 테스트 수를 집계한다.
- [ ] **Step 2: 문서를 갱신한다.**
- [ ] **Step 3: 커밋한다.** `docs: sdk client authentication and four-eyes hardening`
- [ ] **Step 4: 배포 준비 목록을 작성한다.** 실행하지 않는다. 사용자 확인 후 진행할 운영 전환 체크리스트를 리포트에 적는다(spec 5장). 브라우저 E2E는 사용자 요청 시에만 한다.
