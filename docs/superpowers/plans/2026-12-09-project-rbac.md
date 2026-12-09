# 프로젝트 관리 & 프로젝트별 권한(RBAC) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 프로젝트 단위로 사용자를 격리하고(프로젝트별 OPERATOR/VIEWER), 최고관리자 전용 프로젝트 관리(등록·수정·보관·2단계 영구 삭제)와 운영자 위임형 사용자 관리를 제공한다.

**Architecture:** `project_members` 매핑 테이블을 신설하고, 기존 `RbacAccessInterceptor`가 요청의 `projectKey`(경로 변수 → 쿼리 파라미터 → `@ProjectScoped` resolver)를 추출해 매 요청 DB로 역할을 판정한다(fail-closed). 비 SUPER_ADMIN의 그룹·메뉴 기반 API 판정은 제거하고, 메뉴는 `/session` 호출마다 프로젝트 역할에서 계산한다. 감사·승인 주체는 `X-Operator` 헤더 대신 세션 사용자다.

**Tech Stack:** Spring Boot 3.3, Java 17, Spring Data JPA, Flyway, H2(로컬/테스트, PostgreSQL 모드)·PostgreSQL(k8s), JUnit 5 + MockMvc, React 18 + Vite + TypeScript.

**Spec:** `docs/superpowers/specs/2026-12-09-project-rbac-design.md`

## Global Constraints

- 마이그레이션 파일명: `V6__project_rbac.sql`. 기존 V1~V5 수정 금지.
- 프로젝트 역할 값: `OPERATOR`, `VIEWER` (문자열 저장). 프로젝트 상태: `ACTIVE`, `ARCHIVED`.
- 쓰기 메서드 = POST, PUT, PATCH, DELETE.
- 영구 삭제 조건: 보관 후 **7일** 경과, 최근 **10분** 내 heartbeat 인스턴스 없음, RUNNING 배치 없음, `confirmProjectKey` 일치, OTP 일치.
- `projectKey` 형식: `^[a-z0-9][a-z0-9-]{2,63}$`, 생성 후 변경 불가.
- SDK 경로(`/api/v1/sync/**`, `/api/v1/telemetry/**`, `/api/v1/agent/**`)는 동작 변경 없음(보관 상태 포함).
- 승인·반려: 같은 프로젝트의 OPERATOR 중 요청자가 아닌 사람 또는 SUPER_ADMIN. 요청자=승인자 거부(예외 없음).
- 감사 로그 액션: `CREATE_PROJECT`, `UPDATE_PROJECT`, `ARCHIVE_PROJECT`, `RESTORE_PROJECT`, `DELETE_PROJECT`, `DELETE_PROJECT_REJECTED`, `GRANT_PROJECT_ROLE`, `CHANGE_PROJECT_ROLE`, `REVOKE_PROJECT_ROLE`, `PROJECT_ACCESS_DENIED`.
- AGENTS.md: PORTFOLIO.md(기능 목록·심층 분석·테스트 결과) 반드시 갱신. 서버(8080/3000)는 요청 시에만 기동하고 확인 후 종료.
- 빌드/테스트 환경: `export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home`, 루트에서 `./mvnw -q -pl daram-management-api -am test`. UI는 `cd daram-admin-ui && npm run build`.

## Review Focus

1. **OPERATOR가 자기 권한 밖 프로젝트를 섞어 사용자 생성 요청** (`memberships`에 남의 프로젝트 1개 포함) → 사용자 자체가 생성되지 않아야 함(부분 생성 금지). → Task 6 `createUserWithForeignProjectRollsBackEntirely`.
2. **권한 회수 직후 같은 세션으로 요청** → 재로그인 없이 즉시 403. → Task 3 `revokedMemberIsDeniedImmediatelyWithSameSession`.
3. **보관된 프로젝트에 SDK가 계속 heartbeat/스냅샷 요청** → 정상 응답(콘솔만 동결). → Task 5 `archivedProjectStillServesSdkSnapshot`.
4. **`projectKey` 대소문자/형식 우회** (`/configs/YSG/DEV/...`, 존재하지 않는 키) → 멤버십 없음으로 403(404로 존재 여부 노출 금지). → Task 3 `unknownOrCaseVariantProjectKeyIsDenied`.
5. **운영자가 다른 운영자를 강등해 프로젝트 운영자가 0명** → 허용(자기 자신만 금지). 단, 마지막 OPERATOR를 VIEWER로 바꾸거나 회수하는 것은 거부 → Task 6 `cannotRemoveLastOperatorOfProject`. (설계자 결정: 스펙의 "운영자 0명 사고 방지" 의도를 타인 강등에도 적용. SUPER_ADMIN은 예외.)

---

## File Structure

**Backend (`daram-management-api/src/main/java/com/daram/admin/management/`)**
- `domain/ProjectRole.java` (new) — enum `OPERATOR, VIEWER`, `boolean canWrite()`.
- `domain/ProjectStatus.java` (new) — enum `ACTIVE, ARCHIVED`.
- `domain/ProjectMemberEntity.java` (new), `repository/ProjectMemberRepository.java` (new).
- `domain/ProjectEntity.java` (modify) — `status`, `archivedAt`, `archivedBy`.
- `security/project/ProjectAccessService.java` (new) — 역할 조회 단일 진입점.
- `security/project/ProjectScoped.java`, `ProjectAgnostic.java`, `ProjectKeyResolver.java`, `ApiCallRecordProjectKeyResolver.java` (new).
- `security/interceptor/RbacAccessInterceptor.java` (modify) — 프로젝트 검사.
- `security/SessionUsers.java` (new) — `static AuthDto.LoginSuccessResponse current(HttpServletRequest)`.
- `service/ProjectAdminService.java` (new) — 등록·수정·보관·복구·삭제 미리보기·영구 삭제.
- `service/ProjectMemberService.java` (new) — 멤버 관리 + 운영자 규칙.
- `controller/ProjectAdminController.java` (new, `/api/v1/admin/projects`), `controller/ProjectMemberController.java` (new, `/api/v1/projects/{projectKey}/members`).
- `controller/ProjectController.java` (modify) — 목록 필터링, `POST` 제거(관리 API로 이동).
- `service/AuthService.java`, `controller/AuthController.java`, `dto/AuthDto.java` (modify) — 메뉴 계산, `projectRoles`, 사용자 API 범위, 그룹 변경 API 제거.
- `service/ApprovalService.java`, `controller/ConfigurationController.java`, `SecretController.java`, `BatchGovernanceController.java`, `MonitoringController.java` (modify) — 세션 사용자.
- `security/DataInitializer.java` (modify) — 로컬 멤버십 시드.
- `resources/db/migration/V6__project_rbac.sql` (new).

**Tests (`daram-management-api/src/test/java/com/daram/admin/management/`)**
- `support/SessionFixtures.java` (new) — 사용자명으로 로그인 세션(`MockHttpSession`) 생성.
- `security/ProjectAccessInterceptorTest.java`, `security/HandlerProjectScopeCoverageTest.java` (new).
- `service/ProjectAdminServiceTest.java`, `service/ProjectMemberServiceTest.java`, `service/ApprovalRuleTest.java`, `service/MenuComputationTest.java` (new).

**UI (`daram-admin-ui/src/`)**
- `types/index.ts`, `api/client.ts` (modify).
- `App.tsx`, `components/Header.tsx`, `components/Sidebar.tsx` (modify).
- `hooks/useProjectRole.ts` (new) — 현재 프로젝트 역할 → `canWrite`.
- `pages/ProjectManagementPage.tsx` (new), `components/ProjectDeleteWizard.tsx` (new).
- `pages/UserManagementPage.tsx`, `pages/DraftPublishPage.tsx` 및 쓰기 버튼이 있는 페이지들 (modify).

---

### Task 1: 스키마·도메인·이관

**Files:**
- Create: `daram-management-api/src/main/resources/db/migration/V6__project_rbac.sql`
- Create: `domain/ProjectRole.java`, `domain/ProjectStatus.java`, `domain/ProjectMemberEntity.java`, `repository/ProjectMemberRepository.java`
- Modify: `domain/ProjectEntity.java`, `repository/ProjectRepository.java`, `security/DataInitializer.java`
- Test: `src/test/java/.../service/ProjectMemberMigrationTest.java`

**Interfaces:**
- Produces:
  - `enum ProjectRole { OPERATOR, VIEWER; boolean canWrite() }` (OPERATOR만 true)
  - `enum ProjectStatus { ACTIVE, ARCHIVED }`
  - `ProjectMemberEntity { Long id; String projectKey; Long userId; ProjectRole projectRole; String grantedBy; Instant createdAt; Instant updatedAt; }` (`@Enumerated(STRING)`)
  - `ProjectMemberRepository`:
    - `Optional<ProjectMemberEntity> findByProjectKeyAndUserId(String projectKey, Long userId)`
    - `List<ProjectMemberEntity> findByUserId(Long userId)`
    - `List<ProjectMemberEntity> findByProjectKey(String projectKey)`
    - `long countByProjectKeyAndProjectRole(String projectKey, ProjectRole role)`
    - `void deleteByProjectKey(String projectKey)`
  - `ProjectEntity`: `ProjectStatus status` (기본 ACTIVE), `Instant archivedAt`, `String archivedBy`
  - `ProjectRepository`: `List<ProjectEntity> findByProjectKeyIn(Collection<String> keys)`, `List<ProjectEntity> findByStatus(ProjectStatus)`
  - 이후 Task 6에서 사용: `users.last_otp_code VARCHAR(8)`, `users.last_otp_at TIMESTAMP` (OTP 재사용 방지)

- [ ] **Step 1: 실패 테스트 작성** — `ProjectMemberMigrationTest` (`@SpringBootTest @Transactional`)
```java
@Test void existingNonSuperUsersAreMappedToAllProjectsWithTheirRole() {
    Long op = userRepository.findByUsername("operator1").orElseThrow().getId();
    Long viewer = userRepository.findByUsername("viewer1").orElseThrow().getId();
    Long admin = userRepository.findByUsername("admin").orElseThrow().getId();
    assertThat(memberRepository.findByProjectKeyAndUserId("sample-service", op)).get()
        .extracting(ProjectMemberEntity::getProjectRole).isEqualTo(ProjectRole.OPERATOR);
    assertThat(memberRepository.findByProjectKeyAndUserId("sample-service", viewer)).get()
        .extracting(ProjectMemberEntity::getProjectRole).isEqualTo(ProjectRole.VIEWER);
    assertThat(memberRepository.findByUserId(admin)).isEmpty();
}
@Test void projectsDefaultToActive() {
    assertThat(projectRepository.findByProjectKey("sample-service").orElseThrow().getStatus())
        .isEqualTo(ProjectStatus.ACTIVE);
}
```
- [ ] **Step 2: 실패 확인** — `./mvnw -q -pl daram-management-api -am test -Dtest=ProjectMemberMigrationTest -Dsurefire.failIfNoSpecifiedTests=false` → 컴파일 실패.
- [ ] **Step 3: V6 마이그레이션 작성** — 스펙 5.1의 SQL 그대로 + 아래 추가:
  - `ALTER TABLE users ADD COLUMN last_otp_code VARCHAR(8); ALTER TABLE users ADD COLUMN last_otp_at TIMESTAMP;`
  - `USER_MANAGEMENT` 메뉴 `api_patterns`에 `,/api/v1/projects/*/members/**` 추가(`UPDATE menus ...`).
  - `menus` INSERT 전 `SELECT setval(...)`은 H2/PostgreSQL 모두 동작하지 않을 수 있으므로, `PROJECT_MANAGEMENT`는 `id = 13`, `order_no = 13`으로 명시 삽입한다(V2 시드 1~11, V3 `BATCH_GOVERNANCE` = 12). 스펙 5.1 SQL의 id 미지정 INSERT를 이것으로 대체.
- [ ] **Step 4: 엔티티·레포지토리 구현**, `UserEntity`에 `lastOtpCode`, `lastOtpAt` 필드 추가.
- [ ] **Step 5: `DataInitializer` 멤버십 시드** — 사용자·프로젝트 생성 직후, SUPER_ADMIN이 아닌 사용자를 `sample-service`에 V6와 같은 규칙(VIEWER→VIEWER, 그 외→OPERATOR, `grantedBy="seed"`)으로 저장. (H2 신규 DB에서는 Flyway V6 시점에 사용자/프로젝트가 없어 매핑이 비기 때문.)
- [ ] **Step 6: 통과 확인** — Step 2 명령 → PASS. 전체 테스트도 PASS(`ddl-auto: validate` 통과 확인 포함).
- [ ] **Step 7: 커밋** — `feat(rbac): add project_members schema and migrate existing users`

---

### Task 2: 프로젝트 역할 조회 서비스와 스코프 애노테이션

**Files:**
- Create: `security/project/ProjectAccessService.java`, `ProjectScoped.java`, `ProjectAgnostic.java`, `ProjectKeyResolver.java`, `ApiCallRecordProjectKeyResolver.java`
- Create: `security/SessionUsers.java`
- Test: `src/test/java/.../security/ProjectAccessServiceTest.java`

**Interfaces:**
- Consumes: Task 1 레포지토리.
- Produces:
  - `ProjectAccessService`:
    - `Optional<ProjectRole> roleOf(Long userId, String projectKey)` — 프로젝트가 ACTIVE일 때만 값 반환(ARCHIVED/미존재 → empty). 대소문자 그대로 비교(정규화 금지).
    - `Map<String, ProjectRole> rolesOf(Long userId)` — ACTIVE 프로젝트만.
    - `Set<String> operatorProjectKeys(Long userId)`
    - `boolean isOperatorAnywhere(Long userId)`
  - `@Target(METHOD) @Retention(RUNTIME) @interface ProjectScoped { Class<? extends ProjectKeyResolver> resolver(); }`
  - `@Target({METHOD, TYPE}) @Retention(RUNTIME) @interface ProjectAgnostic {}`
  - `interface ProjectKeyResolver { Optional<String> resolve(Map<String, String> uriVariables); }` (스프링 빈으로 등록, 인터셉터가 `applicationContext.getBean(resolverClass)`로 조회)
  - `ApiCallRecordProjectKeyResolver` — `uriVariables.get("recordId")`로 `api_call_records.project_key` 조회.
  - `SessionUsers.current(HttpServletRequest): AuthDto.LoginSuccessResponse` (없으면 `IllegalStateException`), `SessionUsers.currentUsername(HttpServletRequest): String`

- [ ] **Step 1: 실패 테스트 작성** — `ProjectAccessServiceTest`
```java
@Test void roleOfReturnsEmptyForArchivedProject() {
    // operator1은 sample-service OPERATOR (Task 1 시드)
    assertThat(service.roleOf(op1Id, "sample-service")).contains(ProjectRole.OPERATOR);
    archive("sample-service");
    assertThat(service.roleOf(op1Id, "sample-service")).isEmpty();
    assertThat(service.rolesOf(op1Id)).doesNotContainKey("sample-service");
}
@Test void roleOfIsCaseSensitiveAndEmptyForUnknown() {
    assertThat(service.roleOf(op1Id, "SAMPLE-SERVICE")).isEmpty();
    assertThat(service.roleOf(op1Id, "no-such")).isEmpty();
}
@Test void operatorQueries() {
    assertThat(service.isOperatorAnywhere(op1Id)).isTrue();
    assertThat(service.isOperatorAnywhere(viewer1Id)).isFalse();
    assertThat(service.operatorProjectKeys(op1Id)).containsExactly("sample-service");
}
```
- [ ] **Step 2: 실패 확인** — `-Dtest=ProjectAccessServiceTest` → 컴파일 실패.
- [ ] **Step 3: 구현.**
- [ ] **Step 4: 통과 확인** — PASS.
- [ ] **Step 5: 커밋** — `feat(rbac): add project access service and scope annotations`

---

### Task 3: 인터셉터 프로젝트 검사 + 핸들러 분류 + 커버리지 테스트

**Files:**
- Modify: `security/interceptor/RbacAccessInterceptor.java`
- Modify: 모든 비공개 컨트롤러 — `@ProjectAgnostic` 또는 `@ProjectScoped` 부착 (`ProjectController` 목록/단건은 `@ProjectAgnostic`이 아니라 컨트롤러에서 필터링하므로 `@ProjectAgnostic`; `AuthController` 비로그인 외 메서드, `AuditLogController`, `BatchGovernanceController.cronPreview`, `MonitoringController.payload` → `@ProjectScoped(resolver = ApiCallRecordProjectKeyResolver.class)`)
- Create: `src/test/java/.../support/SessionFixtures.java`
- Test: `security/ProjectAccessInterceptorTest.java`, `security/HandlerProjectScopeCoverageTest.java`

**Interfaces:**
- Consumes: Task 2 전체.
- Produces:
  - `SessionFixtures.loginAs(String username): MockHttpSession` — `authService`의 세션 DTO 빌더(`buildSessionUser(UserEntity)`; 없으면 `AuthService`에 package-private로 추출)로 `SESSION_USER_KEY`를 채운다.
  - 인터셉터 판정 규칙(비 SUPER_ADMIN, 공개 경로 아님):
    1. 핸들러가 `HandlerMethod`가 아니면 통과(정적 리소스 등).
    2. `projectKey` 추출: URI 템플릿 변수 → 쿼리 파라미터 → `@ProjectScoped` resolver.
    3. 추출 성공: `roleOf` empty → 403 / 쓰기 메서드 && !canWrite → 403 / 그 외 통과.
    4. 추출 실패: 메서드나 클래스에 `@ProjectAgnostic` → 아래 전역 허용 목록 검사, 없으면 403.
    5. 전역 허용 목록(비 SUPER_ADMIN): `GET /api/v1/projects`, `GET /api/v1/projects/*`, `GET|POST /api/v1/auth/session|logout|page-access`, `GET /api/v1/batches/cron-preview`, `GET|POST /api/v1/auth/users`. 그 외 `@ProjectAgnostic` API는 403.
  - 403 시 `PROJECT_ACCESS_DENIED` 감사 로그(기존 `logWithContext` 사용), 응답 JSON은 기존 형식(`status`, `error: "FORBIDDEN"`, `message`).
  - SUPER_ADMIN: 쓰기 메서드 && 경로 projectKey의 프로젝트가 ARCHIVED → 409 `{"error":"PROJECT_ARCHIVED"}`. 단 `/api/v1/admin/projects/**`는 예외.
  - 기존 그룹 메뉴 API 패턴 검사(5단계)는 비 SUPER_ADMIN에게 더 이상 적용하지 않는다(삭제).

- [ ] **Step 1: 실패 테스트 작성** — `ProjectAccessInterceptorTest` (`@SpringBootTest @AutoConfigureMockMvc @Transactional`). 준비: 프로젝트 `p-other`를 생성하고 operator1을 멤버로 넣지 않음, viewer1은 sample-service VIEWER.
```java
@Test void nonMemberIsDenied() { mvc.perform(get("/api/v1/secrets/p-other/DEV").session(loginAs("operator1"))).andExpect(status().isForbidden()); }
@Test void viewerCanReadButNotWrite() {
    mvc.perform(get("/api/v1/secrets/sample-service/DEV").session(loginAs("viewer1"))).andExpect(status().isOk());
    mvc.perform(post("/api/v1/configs/sample-service/DEV/validate").session(loginAs("viewer1"))).andExpect(status().isForbidden());
}
@Test void operatorCanWrite() { mvc.perform(post("/api/v1/configs/sample-service/DEV/validate").session(loginAs("operator1"))).andExpect(status().is(not(403))); }
@Test void queryParamProjectKeyIsChecked() { mvc.perform(get("/api/v1/monitoring/summary").param("projectKey","p-other").param("envType","DEV").session(loginAs("operator1"))).andExpect(status().isForbidden()); }
@Test void resolverChecksPayloadRecordProject() { /* p-other 소속 api_call_record 저장 후 */ mvc.perform(get("/api/v1/monitoring/records/{id}/payload", id).session(loginAs("operator1"))).andExpect(status().isForbidden()); }
@Test void archivedProjectIsDeniedForMembers() { /* sample-service ARCHIVED */ mvc.perform(get("/api/v1/secrets/sample-service/DEV").session(loginAs("operator1"))).andExpect(status().isForbidden()); }
@Test void superAdminWriteOnArchivedProjectIsConflict() { /* ARCHIVED */ mvc.perform(post("/api/v1/configs/sample-service/DEV/validate").session(loginAs("admin"))).andExpect(status().isConflict()); }
@Test void auditLogsAreSuperAdminOnly() { mvc.perform(get("/api/v1/audit-logs").session(loginAs("operator1"))).andExpect(status().isForbidden()); }
@Test void revokedMemberIsDeniedImmediatelyWithSameSession() {
    MockHttpSession s = loginAs("operator1");
    mvc.perform(get("/api/v1/secrets/sample-service/DEV").session(s)).andExpect(status().isOk());
    memberRepository.delete(memberRepository.findByProjectKeyAndUserId("sample-service", op1Id).orElseThrow());
    mvc.perform(get("/api/v1/secrets/sample-service/DEV").session(s)).andExpect(status().isForbidden());
}
@Test void unknownOrCaseVariantProjectKeyIsDenied() {
    mvc.perform(get("/api/v1/secrets/SAMPLE-SERVICE/DEV").session(loginAs("operator1"))).andExpect(status().isForbidden());
    mvc.perform(get("/api/v1/secrets/no-such/DEV").session(loginAs("operator1"))).andExpect(status().isForbidden());
}
```
- `HandlerProjectScopeCoverageTest`: `RequestMappingHandlerMapping.getHandlerMethods()` 전체를 순회해, 경로가 `/api/v1/sync/**`, `/api/v1/telemetry/**`, `/api/v1/agent/**`, `/api/v1/auth/login/**`, `/api/v1/auth/totp/**`가 아닌 모든 핸들러가 (a) 경로 패턴에 `{projectKey}` 포함, (b) `@RequestParam("projectKey")` 파라미터 보유, (c) `@ProjectScoped`, (d) 메서드/클래스 `@ProjectAgnostic` 중 하나를 만족하는지 assert. 실패 메시지에 누락 핸들러 목록 출력.
- [ ] **Step 2: 실패 확인** — `-Dtest='ProjectAccessInterceptorTest,HandlerProjectScopeCoverageTest'` → FAIL.
- [ ] **Step 3: 인터셉터 구현** — URI 템플릿 변수는 `request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE)`(인터셉터 시점에 채워져 있음).
- [ ] **Step 4: 컨트롤러 애노테이션 부착** — 커버리지 테스트가 지적하는 모든 핸들러.
- [ ] **Step 5: 통과 확인** — 위 두 테스트 + 전체 테스트 PASS.
- [ ] **Step 6: 커밋** — `feat(rbac): enforce per-project roles in RBAC interceptor (fail-closed)`

---

### Task 4: 세션 사용자 식별 + 승인 규칙(A안)

**Files:**
- Modify: `controller/ConfigurationController.java`, `SecretController.java`, `BatchGovernanceController.java`, `MonitoringController.java`, `ProjectController.java` — `@RequestHeader("X-Operator")` 파라미터 제거, `SessionUsers.currentUsername(request)` 사용.
- Modify: `service/ApprovalService.java`
- Test: `service/ApprovalRuleTest.java`

**Interfaces:**
- Consumes: Task 2 `ProjectAccessService`, `SessionUsers`.
- Produces: `ApprovalService.approve(String projectKey, EnvironmentType env, String approverUsername)`, `reject(..., String approverUsername, String reason)` — 시그니처 유지, 내부에서 승인 자격 검사 추가:
  - 승인자가 SUPER_ADMIN이거나 `roleOf(approverId, projectKey) == OPERATOR`가 아니면 `SecurityException`.
  - `draft.createdBy`(요청자, 세션 사용자명)와 같으면 `SecurityException` (SUPER_ADMIN 포함, 예외 없음).
  - 컨트롤러는 `SecurityException` → 403 `{message}`.

- [ ] **Step 1: 실패 테스트 작성** — `ApprovalRuleTest` (MockMvc). 준비: sample-service DEV draft를 operator1 세션으로 저장→validate→request-approval.
```java
@Test void requesterCannotApproveOwnDraft() { approveAs("operator1").andExpect(status().isForbidden()); }
@Test void otherOperatorOfSameProjectCanApprove() { /* locked_user는 LOCKED → 별도 OPERATOR op2를 sample-service에 생성 */ approveAs("op2").andExpect(status().isOk()); }
@Test void viewerCannotApprove() { approveAs("viewer1").andExpect(status().isForbidden()); }
@Test void superAdminCanApprove() { approveAs("admin").andExpect(status().isOk()); }
@Test void forgedXOperatorHeaderIsIgnored() {
    mvc.perform(post(".../approve").session(loginAs("operator1")).header("X-Operator", "someone-else")).andExpect(status().isForbidden());
}
@Test void auditLogRecordsSessionUsername() { /* approve as admin → 최신 APPROVE_DRAFT 감사 로그 operator == "admin" */ }
```
- [ ] **Step 2: 실패 확인** — `-Dtest=ApprovalRuleTest` → FAIL.
- [ ] **Step 3: 구현.**
- [ ] **Step 4: 통과 확인** — PASS + 전체 PASS.
- [ ] **Step 5: 커밋** — `fix(security): use session user for audit and enforce four-eyes approval per project`

---

### Task 5: 프로젝트 관리 API (최고관리자)

**Files:**
- Create: `service/ProjectAdminService.java`, `controller/ProjectAdminController.java`
- Modify: `controller/ProjectController.java` (목록 필터링, `POST` 제거), `service/AuthService.java` (`verifyOtpForReauth` 추가)
- Test: `service/ProjectAdminServiceTest.java`

**Interfaces:**
- Consumes: Task 1, 2. 
- Produces:
  - DTO(`dto/ProjectDto.java` 신규):
    - `CreateProjectRequest(String projectKey, String name, String description, Long initialOperatorUserId /* nullable */)`
    - `UpdateProjectRequest(String name, String description)`
    - `ProjectSummary(String projectKey, String name, String description, ProjectStatus status, Instant createdAt, Instant archivedAt, String archivedBy, long memberCount, Instant permanentDeleteAvailableAt /* archivedAt + 7d, nullable */)`
    - `DeletionPreview(String projectKey, boolean deletable, List<Precondition> preconditions, Map<String, Long> rowCounts)`; `Precondition(String code, boolean passed, String message)` — code: `ARCHIVED_7_DAYS`, `NO_ACTIVE_INSTANCES`, `NO_RUNNING_BATCH`
    - `DeleteProjectRequest(String confirmProjectKey, String otpCode)`
  - `ProjectAdminService`:
    - `ProjectSummary create(CreateProjectRequest, String actor)` — 형식 위반/중복 → `IllegalArgumentException`; `initialOperatorUserId`가 있으면 OPERATOR 멤버로 저장.
    - `ProjectSummary update(String key, UpdateProjectRequest, String actor)`
    - `void archive(String key, String actor)`, `void restore(String key, String actor)`
    - `DeletionPreview previewDeletion(String key)`
    - `Map<String, Long> deletePermanently(String key, DeleteProjectRequest, String actorUsername)` — 전제 조건 재검사, `confirmProjectKey` 불일치/OTP 실패/조건 미충족 → `IllegalStateException` + `DELETE_PROJECT_REJECTED` 감사 로그(실패 사유) 기록 후 throw(감사 로그는 `REQUIRES_NEW`로 롤백되지 않게).
    - `Clock` 주입(테스트에서 7일 경과 시뮬레이션).
  - 삭제 대상 테이블(`project_key` 보유): `configuration_drafts`, `configuration_snapshots`, `outbox_events`(project_key 없으면 제외), `secrets`, `runtime_instances`, `api_call_records`(+ `api_call_payloads`는 record id로 연쇄), `test_jobs`, `batch_jobs`, `batch_trigger_commands`, `batch_job_executions`, `batch_distributed_locks`는 `project_key` 컬럼이 없으므로 제외(TTL로 자연 만료), `project_members`, 마지막으로 `projects`. 실제 목록은 마이그레이션 V1~V6에서 `project_key` 컬럼을 grep해 확정하고 테스트에 고정한다.
  - `AuthService.verifyOtpForReauth(String username, String otpCode): boolean` — `TotpUtil.verifyCode` + 같은 코드가 `lastOtpCode`이고 `lastOtpAt`이 90초 이내면 false. 성공 시 `lastOtpCode/At` 갱신. 로그인 2단계에서도 성공 시 동일 필드 갱신.
  - 엔드포인트(`/api/v1/admin/projects`, 컨트롤러 메서드는 `@ProjectAgnostic`, 인터셉터는 SUPER_ADMIN만 통과시키므로 추가로 컨트롤러에서 `SessionUsers.current(request).getRole()==SUPER_ADMIN` 재확인):
    - `GET /` → `List<ProjectSummary>`, `POST /`, `PUT /{projectKey}`, `POST /{projectKey}/archive`, `POST /{projectKey}/restore`, `GET /{projectKey}/deletion-preview`, `DELETE /{projectKey}` (body `DeleteProjectRequest`) → `{deleted: rowCounts}`. 오류: `IllegalArgumentException` → 400, `IllegalStateException` → 409.
    - 주의: `/api/v1/admin/projects/{projectKey}` 경로에 `{projectKey}`가 있어 인터셉터가 멤버십 검사를 하게 된다. 인터셉터에서 `/api/v1/admin/**`는 프로젝트 검사 전에 "SUPER_ADMIN 아니면 403"으로 처리(Task 3 규칙 보강).
  - `ProjectController`: `GET /api/v1/projects` — SUPER_ADMIN 전체(status 포함), 그 외 `rolesOf` 키의 ACTIVE 프로젝트. `GET /{projectKey}` 동일 규칙(권한 없으면 403).

- [ ] **Step 1: 실패 테스트 작성** — `ProjectAdminServiceTest`
```java
@Test void rejectsInvalidOrDuplicateKey() { /* "AB", "Upper-Case", "sample-service" → IllegalArgumentException */ }
@Test void createWithInitialOperator() { /* p-new 생성, operator1 OPERATOR 멤버 확인, CREATE_PROJECT 감사 로그 */ }
@Test void archiveAndRestore() { /* status/archivedAt/archivedBy 변화 */ }
@Test void cannotDeleteBeforeSevenDays() { /* archive 후 clock +6d23h → previewDeletion ARCHIVED_7_DAYS false, deletePermanently IllegalStateException + DELETE_PROJECT_REJECTED */ }
@Test void cannotDeleteActiveProject() { /* 보관 안 함 → IllegalStateException */ }
@Test void cannotDeleteWithRecentHeartbeat() { /* runtime_instances last_heartbeat_at = now-5m → NO_ACTIVE_INSTANCES false */ }
@Test void cannotDeleteWithRunningBatch() { /* batch_job_executions RUNNING → NO_RUNNING_BATCH false */ }
@Test void rejectsWrongConfirmKeyOrOtp() { /* "sample-servic" / 틀린 OTP / 직전 사용 OTP 재사용 */ }
@Test void deletesAllRowsOfProject() {
    // p-del에 draft, snapshot, secret, batch_job, execution, api_call_record+payload, member 생성 → archive → clock +7d1m
    Map<String, Long> counts = service.deletePermanently("p-del", new DeleteProjectRequest("p-del", validOtp), "admin");
    assertThat(counts).containsEntry("secrets", 1L);
    // 모든 대상 테이블에서 project_key='p-del' 행 0건 (JdbcTemplate로 검증), sample-service 데이터는 그대로
}
@Test void archivedProjectStillServesSdkSnapshot() {
    // sample-service DEV publish → archive → GET /api/v1/sync/snapshot?projectKey=sample-service&envType=DEV (세션 없음) → 200
}
```
- 컨트롤러 MockMvc: `operatorCannotCallAdminProjects()` → `/api/v1/admin/projects` 403; `listProjectsFiltersByMembership()` → operator1은 `p-other` 미포함.
- [ ] **Step 2: 실패 확인** — `-Dtest=ProjectAdminServiceTest` → FAIL.
- [ ] **Step 3: 구현.** 삭제는 단일 `@Transactional`, 테이블별 `JdbcTemplate.update("DELETE FROM t WHERE project_key = ?")` 결과 건수를 `LinkedHashMap`에 수집. `DELETE_PROJECT` 감사 로그 detail에 건수 JSON.
- [ ] **Step 4: 통과 확인** — PASS + 전체 PASS.
- [ ] **Step 5: 커밋** — `feat(project): super-admin project management with two-step permanent deletion`

---

### Task 6: 멤버 관리 + 사용자 API 범위 + 메뉴/세션

**Files:**
- Create: `service/ProjectMemberService.java`, `controller/ProjectMemberController.java`
- Modify: `service/AuthService.java` (`createUser`, `listUsers`, `getMenusForUser`, 세션 DTO), `controller/AuthController.java` (그룹 변경 API 제거, `/session`이 매번 재계산), `dto/AuthDto.java`
- Test: `service/ProjectMemberServiceTest.java`, `service/MenuComputationTest.java`

**Interfaces:**
- Consumes: Task 1, 2, 3.
- Produces:
  - `ProjectMemberService`:
    - `List<MemberDto> list(String projectKey)` — `MemberDto(Long userId, String username, String email, ProjectRole role, String grantedBy, Instant updatedAt)`
    - `MemberDto upsert(String projectKey, Long targetUserId, ProjectRole role, String actorUsername)` — 신규면 `GRANT_PROJECT_ROLE`, 변경이면 `CHANGE_PROJECT_ROLE`.
    - `void revoke(String projectKey, Long targetUserId, String actorUsername)` — `REVOKE_PROJECT_ROLE`.
    - `Optional<UserLookupDto> findUserByExactUsername(String username)` — `UserLookupDto(Long id, String username)`만 반환.
    - 규칙(`SecurityException` → 403): 대상이 SUPER_ADMIN, 비 SUPER_ADMIN actor가 자기 자신 대상, 비 SUPER_ADMIN actor가 해당 프로젝트 OPERATOR 아님. 규칙(`IllegalStateException` → 409): 결과적으로 그 프로젝트 OPERATOR가 0명이 되는 변경(비 SUPER_ADMIN actor일 때만).
  - 엔드포인트 `/api/v1/projects/{projectKey}/members`: `GET /`, `PUT /{userId}` body `{role}`, `DELETE /{userId}`; `GET /api/v1/projects/{projectKey}/members/lookup?username=` (OPERATOR 필요 — GET이지만 서비스에서 OPERATOR 확인).
  - `AuthDto.CreateUserRequest`: `role`, `groupId` 제거 → `List<MembershipRequest> memberships` (`MembershipRequest(String projectKey, ProjectRole role)`). SUPER_ADMIN이 최고관리자를 만드는 경우만 `boolean superAdmin` 허용(비 SUPER_ADMIN이 true면 403).
  - `AuthService.createUser(CreateUserRequest, String actor)`: 비 SUPER_ADMIN actor는 `memberships` 1개 이상 + 전부 `operatorProjectKeys(actor)`에 포함이어야 함(아니면 `SecurityException`, 아무것도 저장 안 됨). 저장 시 `users.role` = 멤버십에 OPERATOR가 있으면 OPERATOR 아니면 VIEWER, `group_id` = 2(SUPER_ADMIN은 1). 사용자+멤버십 한 트랜잭션.
  - `AuthService.listUsers(String actor)`: SUPER_ADMIN 전체; 운영자는 `operatorProjectKeys`에 멤버십이 있는 비 SUPER_ADMIN 사용자만, `UserSummaryDto.projectRoles`(신규 필드 `Map<String, ProjectRole>`)는 그 키들로 제한.
  - `AuthDto.LoginSuccessResponse`에 `Map<String, ProjectRole> projectRoles` 추가. `GET /api/v1/auth/session`은 세션의 userId로 메뉴·`projectRoles`를 **다시 계산**해 응답하고 세션 값도 갱신.
  - `getMenusForUser`: 스펙 5.3 규칙. 프로젝트 범위 메뉴 코드 = `DASHBOARD, SYSTEM_API, FEATURE_FLAGS, SYSTEM_POLICIES, SECRETS, DRAFT_PUBLISH, SNAPSHOTS, BATCH_GOVERNANCE, MONITORING, TEST_CONSOLE`; OPERATOR가 하나라도 있으면 `USER_MANAGEMENT` 추가; `canWrite` = OPERATOR 하나라도 있으면 true(표시 힌트).
  - 삭제: `PUT /api/v1/auth/users/{id}/group`, `AuthService.updateUserGroup`, `GET /api/v1/auth/groups`는 SUPER_ADMIN 전용으로 유지(UI에서 미사용 시 제거 가능 — 제거).

- [ ] **Step 1: 실패 테스트 작성** — `ProjectMemberServiceTest`
```java
@Test void operatorCanGrantOwnProjectOnly() { /* operator1: sample-service upsert OK, p-other → SecurityException */ }
@Test void operatorCannotChangeSelf() { }
@Test void cannotTargetSuperAdmin() { }
@Test void cannotRemoveLastOperatorOfProject() { /* sample-service OPERATOR가 operator1, locked_user → op1이 locked_user 회수 OK, 그 뒤 마지막 1명 변경 시도는 self라 403 / admin(SUPER)은 마지막 운영자 회수 가능 */ }
@Test void createUserWithForeignProjectRollsBackEntirely() {
    assertThatThrownBy(() -> authService.createUser(req("newbie", List.of(m("sample-service", VIEWER), m("p-other", VIEWER))), "operator1"))
        .isInstanceOf(SecurityException.class);
    assertThat(userRepository.existsByUsername("newbie")).isFalse();
}
@Test void operatorCreateUserRequiresMembership() { /* memberships 빈 목록 → SecurityException */ }
@Test void operatorListSeesOnlyOwnProjectUsersAndRoles() { /* p-other에만 속한 사용자 미노출, 공유 사용자의 projectRoles에 p-other 키 없음, admin 미노출 */ }
@Test void lookupReturnsOnlyIdAndUsername() { }
```
- `MenuComputationTest`: viewer-only 사용자 → `SECRETS` 메뉴 포함·`USER_MANAGEMENT`·`AUDIT_LOGS` 미포함; operator → `USER_MANAGEMENT` 포함; 멤버십 0 → 빈 메뉴; 승격 후 `/api/v1/auth/session` 재호출 시 `projectRoles` 즉시 반영(MockMvc, 같은 세션).
- [ ] **Step 2: 실패 확인** — `-Dtest='ProjectMemberServiceTest,MenuComputationTest'` → FAIL.
- [ ] **Step 3: 구현.** 기존 `AuthServiceTest`의 `createUser` 호출부를 새 요청 형식으로 수정.
- [ ] **Step 4: 통과 확인** — PASS + 전체 PASS.
- [ ] **Step 5: 커밋** — `feat(rbac): delegated per-project member management and project-derived menus`

---

### Task 7: UI — 프로젝트 선택·역할 반영·관리 화면

**Files:**
- Modify: `daram-admin-ui/src/types/index.ts`, `api/client.ts`, `App.tsx`, `components/Header.tsx`, `components/Sidebar.tsx`, `pages/UserManagementPage.tsx`, `pages/DraftPublishPage.tsx`, 쓰기 버튼이 있는 페이지(`ApiConfigPage`, `FeatureFlagsPage`, `SystemPoliciesPage`, `SecretsPage`, `SnapshotsPage`, `BatchManagementPage`)
- Create: `hooks/useProjectRole.ts`, `pages/ProjectManagementPage.tsx`, `components/ProjectDeleteWizard.tsx`

**Interfaces:**
- Consumes: Task 5, 6 엔드포인트와 DTO(필드명 동일하게 TS 타입 정의).
- Produces:
  - `types`: `ProjectRole = 'OPERATOR' | 'VIEWER'`, `ProjectStatus = 'ACTIVE' | 'ARCHIVED'`, `Project`에 `status?`, `AuthSessionUser.projectRoles: Record<string, ProjectRole>`, `ProjectSummary`, `DeletionPreview`, `Precondition`, `ProjectMember`, `UserSummary.projectRoles`.
  - `client.ts`: `X-Operator` 헤더와 `operator`/`approver` 기본 인자 전부 제거. 추가: `fetchAdminProjects`, `createProject`, `updateProject`, `archiveProject`, `restoreProject`, `fetchDeletionPreview`, `deleteProjectPermanently(key, confirmProjectKey, otpCode)`, `fetchProjectMembers`, `upsertProjectMember(key, userId, role)`, `revokeProjectMember`, `lookupUser(key, username)`; `createUser(data: { username; password; email; memberships: {projectKey; role}[]; superAdmin?: boolean })`. `updateUserGroup`, `fetchGroups` 제거.
  - `useProjectRole(session, projectKey): { role: ProjectRole | 'SUPER_ADMIN' | null; canWrite: boolean }`.

- [ ] **Step 1: `App.tsx`/`Header.tsx`** — 하드코딩 기본 프로젝트(`sample-service`) 제거, `fetchProjects()` 첫 항목 선택, 목록이 비면 "배정된 프로젝트가 없습니다" 화면. 헤더에 선택 프로젝트 역할 배지(운영자/조회자/최고관리자). 페이지 이동(`activeTab` 변경) 시 `fetchSession()` 재호출로 `projectRoles` 갱신.
- [ ] **Step 2: 쓰기 버튼 비활성화** — 각 페이지에 `canWrite` prop을 전달하고 저장·삭제·배포·트리거 버튼에 `disabled={!canWrite}` + 툴팁 "조회 권한만 있습니다".
- [ ] **Step 3: `DraftPublishPage`** — 승인/반려 버튼: `canWrite`가 아니거나 `draft.createdBy === session.username`이면 비활성화, 후자에 "요청자 본인은 승인할 수 없습니다" 안내.
- [ ] **Step 4: `ProjectManagementPage` + `ProjectDeleteWizard`** (SUPER_ADMIN, 메뉴 `PROJECT_MANAGEMENT`, `Sidebar`의 `allNavItems`에 `{ id: 'project-management', menuCode: 'PROJECT_MANAGEMENT', label: '프로젝트 관리', icon: <FolderKanban/> }` 추가): 목록(키, 이름, 상태, 멤버 수, 생성일, 보관일), 등록/수정 모달(키는 수정 불가, 형식 검증 메시지), 보관/복구 버튼(확인 다이얼로그), 영구 삭제 위저드 4단계(미리보기 체크리스트+건수 → 키 타이핑(일치해야 다음) → OTP 6자리 → 실행 결과 건수). `permanentDeleteAvailableAt` 이전이면 남은 기간 표시하고 위저드 진입 버튼 비활성화.
- [ ] **Step 5: `UserManagementPage`** — 그룹 열/편집 제거, "프로젝트 역할" 열(`projectRoles` 배지). 운영자에게는 삭제·잠금 해제·비밀번호 재설정 버튼 숨김. 등록 모달: 프로젝트별 역할 선택(선택지 = SUPER_ADMIN은 전체 ACTIVE 프로젝트, 운영자는 `projectRoles`에서 OPERATOR인 프로젝트), 1개 이상 필수. 사용자 행에서 "역할 편집" → 프로젝트별 `upsert`/`revoke`. "기존 사용자 추가" → 아이디 정확 입력 `lookupUser` → 역할 선택.
- [ ] **Step 6: 빌드 확인** — `cd daram-admin-ui && npm run build` → 에러 없이 완료.
- [ ] **Step 7: 커밋** — `feat(ui): project management page, per-project roles and delegated user management`

---

### Task 8: 문서·최종 검증

**Files:**
- Modify: `PORTFOLIO.md`, `docs/02-features-and-architecture.md`, `README.md`, `docs/03-getting-started-and-usage.md`(테스트 수)

- [ ] **Step 1: 전체 테스트** — 루트에서 `./mvnw -q install` → BUILD SUCCESS. 테스트 수 집계: `find . -path '*/surefire-reports/*.txt' -newer pom.xml | xargs grep -h "Tests run" | awk -F'[ ,]+' '{s+=$3} END{print s}'`.
- [ ] **Step 2: PORTFOLIO.md** — 기능 목록 2행(프로젝트 격리 RBAC, 2단계 프로젝트 삭제), 심층 분석 1절(4요소: 문제·설계(fail-closed 인터셉터, 커버리지 테스트, 매 요청 판정)·기술·안전장치(7일 대기·heartbeat·OTP 재사용 방지·트랜잭션 삭제·4-eyes 승인)), ADR(인터셉터 확장 vs 애노테이션 vs Spring Security), QA 테스트 수·케이스 갱신.
- [ ] **Step 3: docs/02** — V6 마이그레이션 행, 권한 모델 설명. README/03 테스트 수 갱신.
- [ ] **Step 4: 로컬 E2E(사용자 요청 시에만 서버 기동)** — 8080·3000 기동 후 브라우저로: viewer1 로그인 → 쓰기 버튼 비활성, operator1 → 사용자 등록 모달에 sample-service만, admin → 프로젝트 관리·보관·삭제 위저드 7일 대기 표시. 확인 후 즉시 서버 종료.
- [ ] **Step 5: 커밋** — `docs: portfolio and architecture docs for project RBAC`
