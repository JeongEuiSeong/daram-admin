# 정책 사용 현황 콘솔 (설정 경계 C안) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 서비스가 하트비트로 선언 정책 키 목록을 보고하고, 관리 콘솔이 서비스별 "다람에 없음 / 값 오류로 기본값 / 정상 / 알 수 없음"을 표시하며, 배포 승인 화면에서 서비스가 기대하는 정책이 사라지면 경고한다.

**Architecture:** SDK `ConfigurationSyncClient`가 `SystemPolicyClient.report()`에서 두 키 목록을 뽑아 하트비트에 싣는다. 관리 API는 `runtime_instances`의 두 TEXT(JSON 배열) 컬럼에 덮어쓰고, 새 `GET /api/v1/projects/{projectKey}/policy-usage`가 최근 5분 하트비트 인스턴스를 `client_name`별로 합쳐 최신 배포 스냅샷과 비교한다. UI는 이 응답으로 정책·모니터링 화면을 그리고, 배포 경고는 브라우저에서 Draft와 비교해 계산한다.

**Tech Stack:** Spring Boot 3.3.5 / Java 17, JPA + Flyway(PostgreSQL, 테스트는 기존 설정), JUnit 5 + MockMvc + AssertJ, React + TypeScript + Tailwind(Vite, 테스트 러너 없음 → `npm run build`의 `tsc`로 검증).

**Spec:** [docs/superpowers/specs/2026-12-11-policy-usage-console-design.md](../specs/2026-12-11-policy-usage-console-design.md)

## Global Constraints

- 정책 **값**은 하트비트·DB·API 응답·로그 어디에도 싣지 않는다. 키 이름만.
- 하트비트는 목록 검증 실패로 거부되지 않는다(항상 200). SDK 쪽 보고 생성 실패도 하트비트 전송을 막지 않는다.
- SDK: `declaredPolicyKeys`는 카탈로그 없으면 `[]`(null 금지). `report()` 예외·null이면 두 필드 모두 생략(null) → 서버에서 "알 수 없음".
- SDK: `fallbackPolicyKeys` = `usingFallback` − `missingInSnapshot` (스냅샷에 있으나 값 오류/빈 값인 키만).
- 서버 정제: null/공백 제거, trim, 중복 제거, 정렬, 키 최대 128자, 목록 최대 500개. 초과는 잘라 저장 + WARN(인스턴스 ID·키 개수만).
- 서버: 필드가 null이면 해당 컬럼을 NULL로 **덮어쓴다**.
- 마이그레이션: `V9__instance_policy_report.sql`, 컬럼 `declared_policy_keys TEXT NULL`, `fallback_policy_keys TEXT NULL`.
- 생존 기준: `last_heartbeat_at`이 최근 **5분** 이내. `runtime_instances.status`는 쓰지 않는다.
- `client_name`이 null인 인스턴스는 `"(이름 없음)"`으로 묶는다.
- policy-usage는 프로젝트 VIEWER 이상(경로 변수 `{projectKey}` → 기존 `RbacAccessInterceptor` 규칙), 없는 프로젝트는 404. 읽기 전용.
- 배포 경고는 배포를 막지 않는다. 문구: 제목 `이 배포 후 서비스가 기대하는 정책이 없어집니다 (배포는 가능합니다)`, 꼬리 `삭제된 정책은 해당 서비스에서 코드 기본값으로 동작합니다.`, 구분 라벨 `이번 변경으로 삭제` / `이미 다람에 없음`, 조회 실패 문구 `서비스 정책 사용 현황을 불러오지 못했습니다`.
- 커밋 트레일러: `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- 로컬 빌드는 JDK 21: `export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home`, 루트에서 `./mvnw`.

## Review Focus

1. **구 SDK 인스턴스와 신 SDK 인스턴스가 롤아웃 중 섞임** → 합집합으로 보이고 `reportingInstances < liveInstances`; 구 SDK만 남은 서비스는 "알 수 없음"이지 "정상"이 아님. (Task 3 `mixedOldAndNewInstances`)
2. **신 SDK → 구 SDK 롤백** → 이전 보고가 NULL로 지워져 "알 수 없음"이 됨. (Task 2 `nullFieldsClearPreviousReport`)
3. **선언 0개 서비스** (`declaredPolicyKeys=[]`) → "정상(선언 0)"이며 "알 수 없음"과 구분. (Task 3 `emptyDeclarationIsReportingNotUnknown`)
4. **Draft에서 정책 키 이름 변경** → 삭제+추가로 보아 옛 키가 "이번 변경으로 삭제" 경고. (Task 5 `computeDraftPolicyWarnings` 케이스)
5. **비정상 목록(600개, 200자 키, 공백·중복)** → 잘라 저장, 하트비트 200. (Task 2 `oversizedListIsTruncatedNotRejected`)

---

### Task 1: SDK 하트비트에 정책 보고 싣기

**Files:**
- Create: `daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/sync/HeartbeatPayload.java`
- Modify: `daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/sync/ConfigurationSyncClient.java` (생성자, `sendHeartbeat`)
- Modify: `daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/config/DaramAutoConfiguration.java:152-157`
- Test: `daram-sdk-spring-boot-starter/src/test/java/com/daram/admin/sdk/sync/HeartbeatPayloadTest.java`

**Interfaces:**
- Produces (HTTP 계약, Task 2가 받음): 하트비트 JSON에 `declaredPolicyKeys: string[] | null`, `fallbackPolicyKeys: string[] | null` 추가. 기존 필드(`instanceId, projectKey, envType, ipAddress, currentVersion`) 유지.
- `public record HeartbeatPayload(String instanceId, String projectKey, EnvironmentType envType, String ipAddress, Long currentVersion, List<String> declaredPolicyKeys, List<String> fallbackPolicyKeys)`
- `static HeartbeatPayload HeartbeatPayload.of(String instanceId, String projectKey, EnvironmentType envType, String ipAddress, Long currentVersion, SystemPolicyClient policyClient)` — `policyClient`가 null이면 `declared=[]`, `fallback=[]`; `report()`가 던지거나 null이면 둘 다 null.
- `ConfigurationSyncClient` 새 생성자 `(LocalSnapshotStore, DaramSdkProperties, DaramRestClientFactory, SystemPolicyClient /* nullable */)`, 기존 3인자 생성자는 `null`로 위임. 자동 구성은 `ObjectProvider<SystemPolicyClient>.getIfAvailable()`을 넘긴다.

- [ ] **Step 1: 실패하는 테스트 작성** — `HeartbeatPayloadTest`

```java
@Test void nullClientSendsEmptyLists()           // of(..., null) → declared=[] , fallback=[]
@Test void fallbackExcludesMissingKeys()          // report: declared=[A,B,C], missing=[C], usingFallback=[B,C] → declared=[A,B,C], fallback=[B]
@Test void reportFailureOmitsBothLists()          // mock report() throws RuntimeException → declared=null, fallback=null
@Test void nullReportOmitsBothLists()             // mock report() returns null → 둘 다 null
@Test void listsAreSorted()                       // declared=[C,A] → [A,C]
@Test void serializedJsonCarriesNoValues()        // ObjectMapper로 직렬화한 문자열에 스냅샷 정책 값 문자열("secret-value")이 없음, 필드명 declaredPolicyKeys/fallbackPolicyKeys 존재
```
`SystemPolicyClient`는 Mockito mock(`report()` stub)으로, `serializedJsonCarriesNoValues`는 실제 `SystemPolicyClient` + `LocalSnapshotStore`에 값 `"secret-value"`인 정책을 넣어 만든다.

- [ ] **Step 2: 실패 확인** — `./mvnw -q -pl daram-sdk-spring-boot-starter test -Dtest=HeartbeatPayloadTest` → 컴파일 실패(HeartbeatPayload 없음)

- [ ] **Step 3: `HeartbeatPayload` 구현, `sendHeartbeat`가 로컬 record 대신 `HeartbeatPayload.of(...)` 사용, 생성자·자동 구성 연결** — `of`는 `try/catch (RuntimeException)`로 감싸 보고 실패 시 null 필드. 하트비트 전송 경로의 기존 예외 처리는 그대로.

- [ ] **Step 4: 통과 확인** — 같은 명령 PASS, 이어서 `./mvnw -q -pl daram-sdk-spring-boot-starter test` 전체 PASS(기존 90 + 6)

- [ ] **Step 5: Commit** — `feat(sdk): report declared/fallback policy keys in heartbeat`

---

### Task 2: 관리 API 하트비트 수신·저장 (V9)

**Files:**
- Create: `daram-management-api/src/main/resources/db/migration/V9__instance_policy_report.sql`
- Create: `daram-management-api/src/main/java/com/daram/admin/management/service/PolicyKeyListCodec.java`
- Modify: `daram-management-api/src/main/java/com/daram/admin/management/domain/RuntimeInstanceEntity.java` (필드 2개)
- Modify: `daram-management-api/src/main/java/com/daram/admin/management/controller/RuntimeSyncController.java` (`HeartbeatRequest` 필드 2개, `heartbeat` 저장)
- Test: `daram-management-api/src/test/java/com/daram/admin/management/service/PolicyKeyListCodecTest.java`, `daram-management-api/src/test/java/com/daram/admin/management/controller/HeartbeatPolicyReportTest.java`

**Interfaces:**
- Consumes: Task 1 하트비트 JSON 필드.
- Produces: `RuntimeInstanceEntity.declaredPolicyKeysJson: String`(`declared_policy_keys`), `fallbackPolicyKeysJson: String`(`fallback_policy_keys`) — null = 보고 없음.
- `@Component PolicyKeyListCodec`: `String encode(List<String> keys, String instanceId)` (null → null; 정제 후 JSON 배열 문자열, 잘림 시 WARN), `List<String> decode(String json)` (null → null, 파싱 실패 → null + WARN). 상수 `MAX_KEYS = 500`, `MAX_KEY_LENGTH = 128`. 128자 초과 키는 **버린다**(잘라 붙이면 다른 키처럼 보임). 500개 초과는 정렬 후 앞 500개.

- [ ] **Step 1: 실패하는 테스트 작성**

`PolicyKeyListCodecTest`:
```java
@Test void nullStaysNull()                 // encode(null) == null, decode(null) == null
@Test void emptyListEncodesToEmptyArray()  // encode([]) == "[]"
@Test void sanitizes()                     // encode([" B ", "A", "", null, "A"]) → decode == [A, B]
@Test void dropsOverlongKeys()             // 129자 키 제외, 128자 키 유지
@Test void capsAt500()                     // 600개 → 500개
@Test void corruptJsonDecodesToNull()      // decode("not-json") == null
```
`HeartbeatPolicyReportTest` (`@SpringBootTest @AutoConfigureMockMvc @Transactional`, 키는 `SdkKeyService.createClient(project, DEV, "svc-a", "tester").rawKey()`, 헤더 `X-Daram-Client-Key`, 패턴은 `SdkScopeIsolationTest` 참고):
```java
@Test void storesReportedKeys()                    // 하트비트 declared=[B,A], fallback=[A] → 행 decode: [A,B] / [A], client_name=svc-a
@Test void nullFieldsClearPreviousReport()         // 1차 목록 전송 → 2차 필드 생략 → 두 컬럼 NULL
@Test void oversizedListIsTruncatedNotRejected()   // 600개 + 200자 키 → status 200, 저장 500개
@Test void legacyHeartbeatStillAccepted()          // 새 필드 없는 기존 본문 → 200, 컬럼 NULL
```

- [ ] **Step 2: 실패 확인** — `./mvnw -q -pl daram-management-api test -Dtest='PolicyKeyListCodecTest,HeartbeatPolicyReportTest'` → 컴파일 실패

- [ ] **Step 3: 구현** — V9 SQL은 `ALTER TABLE runtime_instances ADD COLUMN declared_policy_keys TEXT NULL; ADD COLUMN fallback_policy_keys TEXT NULL;`. 엔티티는 `@Column(name=..., columnDefinition="TEXT")`. `heartbeat()`에서 `instance.setDeclaredPolicyKeysJson(codec.encode(request.getDeclaredPolicyKeys(), request.getInstanceId()))`, fallback 동일 — 기존 저장 흐름 그대로.

- [ ] **Step 4: 통과 확인** — 같은 명령 PASS, 이어서 `./mvnw -q -pl daram-management-api test` 전체 PASS

- [ ] **Step 5: Commit** — `feat(api): store SDK policy key report from heartbeat (V9)`

---

### Task 3: policy-usage 조회 API

**Files:**
- Create: `daram-management-api/src/main/java/com/daram/admin/management/dto/PolicyUsageDto.java`
- Create: `daram-management-api/src/main/java/com/daram/admin/management/service/PolicyUsageService.java`
- Create: `daram-management-api/src/main/java/com/daram/admin/management/controller/PolicyUsageController.java`
- Modify: `daram-management-api/src/main/java/com/daram/admin/management/repository/RuntimeInstanceRepository.java`
- Test: `daram-management-api/src/test/java/com/daram/admin/management/controller/PolicyUsageControllerTest.java`

**Interfaces:**
- Consumes: Task 2 `PolicyKeyListCodec.decode`, 엔티티 두 필드; `ConfigurationSnapshotRepository.findTopByProjectKeyAndEnvTypeOrderByVersionDesc`; `ConfigurationSnapshot.findSystemPolicy(key)` (daram-common, contentJson을 `ObjectMapper.readValue(..., ConfigurationSnapshot.class)`로 파싱 — `DraftService:74` 관례).
- Produces (HTTP, Task 4/5가 씀): `GET /api/v1/projects/{projectKey}/policy-usage?envType=DEV` →
  - `PolicyUsageDto.Response(EnvironmentType envType, Long snapshotVersion, List<ClientUsage> clients)` — 스냅샷 없으면 `snapshotVersion=null`
  - `PolicyUsageDto.ClientUsage(String clientName, int liveInstances, int reportingInstances, List<String> declaredKeys, List<String> missingKeys, List<String> fallbackKeys, Instant lastHeartbeatAt)` — clients는 `clientName` 오름차순, 키 목록 정렬.
- Repository: `List<RuntimeInstanceEntity> findByProjectKeyAndEnvTypeAndLastHeartbeatAtAfter(String projectKey, EnvironmentType envType, Instant after)`.
- `PolicyUsageService.usage(String projectKey, EnvironmentType envType, Instant now)` — `LIVE_WINDOW = Duration.ofMinutes(5)`; 컨트롤러는 `Instant.now()` 전달(`Clock` 빈은 도입하지 않음).
- 규칙: `reportingInstances` = declared 컬럼이 non-null인 인스턴스 수. `declaredKeys`/`fallbackKeys` = 보고 인스턴스 합집합. `missingKeys` = declaredKeys 중 최신 스냅샷에 없는 키(스냅샷 없으면 전부). 스냅샷 contentJson 파싱 실패 시 `missingKeys=[]`, `snapshotVersion`은 유지, WARN.
- `envType` 파라미터 필수(없으면 400). 없는 프로젝트는 404(`SdkClientViewController`와 같은 본문 형식).

- [ ] **Step 1: 실패하는 테스트 작성** — `PolicyUsageControllerTest` (`@SpringBootTest @AutoConfigureMockMvc @Transactional @Import(SessionFixtures.class)`, 프로젝트 `sample-service`(시드, `operator1`이 멤버) 사용, 인스턴스는 `RuntimeInstanceRepository`로 직접 저장, 스냅샷은 `ConfigurationSnapshotRepository`로 `systemPolicies:[{policyKey:"A",...},{policyKey:"B",...}]` 저장)

```java
@Test void reportsMissingAndFallback()               // svc-a declared=[A,B,C], fallback=[B] → missing=[C], fallback=[B], live=1, reporting=1
@Test void mixedOldAndNewInstances()                 // svc-a 인스턴스 2개(하나 declared null) → live=2, reporting=1, 합집합
@Test void unionAcrossReportingInstances()           // declared [A] + [B,C] → [A,B,C]
@Test void staleInstancesExcluded()                  // last_heartbeat 6분 전 → clients에 없음; 4분 전 → 포함
@Test void emptyDeclarationIsReportingNotUnknown()   // declared "[]" → reporting=1, declared=[]
@Test void legacyOnlyClientIsUnknown()               // declared null만 → reporting=0, 목록 모두 []
@Test void noSnapshotMeansAllMissing()               // 스냅샷 없음 → snapshotVersion null, missing == declared
@Test void nullClientNameGrouped()                   // client_name null → clientName "(이름 없음)"
@Test void otherEnvExcluded()                        // PROD 인스턴스는 DEV 조회에 없음
@Test void nonMemberForbidden()                      // 비멤버 프로젝트 조회 → 403 (CrossProjectIdorTest의 p-other + operator1)
@Test void unknownProject404()                       // loginAs("admin")(SUPER_ADMIN) + 없는 프로젝트 → 404
@Test void responseCarriesNoPolicyValues()           // 스냅샷 정책 값 "secret-value" 문자열이 응답 본문에 없음
```

- [ ] **Step 2: 실패 확인** — `./mvnw -q -pl daram-management-api test -Dtest=PolicyUsageControllerTest` → 컴파일 실패

- [ ] **Step 3: 구현** — 위 Interfaces 그대로. 컨트롤러는 `SdkClientViewController`와 같은 패키지·형식(`@RestController @RequestMapping("/api/v1/projects/{projectKey}/policy-usage")`).

- [ ] **Step 4: 통과 확인** — 같은 명령 PASS, 이어서 `./mvnw -q -pl daram-management-api test` 전체 PASS (특히 `HandlerProjectScopeCoverageTest`가 새 핸들러를 projectKey 경로 변수로 인정해야 함)

- [ ] **Step 5: Commit** — `feat(api): policy usage endpoint per SDK client`

---

### Task 4: UI 데이터 계층 + 정책 화면 + 모니터링 화면

**Files:**
- Modify: `daram-admin-ui/src/types/index.ts` (타입 추가)
- Modify: `daram-admin-ui/src/api/client.ts` (`fetchPolicyUsage`)
- Create: `daram-admin-ui/src/utils/policyUsage.ts`
- Create: `daram-admin-ui/src/components/PolicyUsagePanel.tsx`
- Modify: `daram-admin-ui/src/pages/SystemPoliciesPage.tsx`, `daram-admin-ui/src/pages/MonitoringPage.tsx`

**Interfaces:**
- Consumes: Task 3 HTTP 응답.
- Produces:
  - `export interface PolicyClientUsage { clientName: string; liveInstances: number; reportingInstances: number; declaredKeys: string[]; missingKeys: string[]; fallbackKeys: string[]; lastHeartbeatAt: string | null }`
  - `export interface PolicyUsageResponse { envType: EnvironmentType; snapshotVersion: number | null; clients: PolicyClientUsage[] }`
  - `export async function fetchPolicyUsage(projectKey: string, envType: EnvironmentType): Promise<PolicyUsageResponse>` (`credentials: 'include'`, 실패 시 throw — `fetchProjectSdkClients` 관례)
  - `utils/policyUsage.ts`: `export type ClientPolicyState = 'UNKNOWN' | 'OK' | 'ISSUES'`; `export function clientPolicyState(c: PolicyClientUsage | undefined): ClientPolicyState` (undefined 또는 `reportingInstances===0` → UNKNOWN; missing/fallback 하나라도 → ISSUES; 아니면 OK); `export function clientsUsingPolicy(usage: PolicyUsageResponse | null, policyKey: string): string[]`.

- [ ] **Step 1: 타입·API·유틸 추가**
- [ ] **Step 2: `PolicyUsagePanel` (props `{ projectKey; envType }`) — 스펙 4.3 스케치대로: 헤더 `서비스가 기대하는 정책` + `{envType} · 스냅샷 v{n}`(null이면 `스냅샷 없음`), 행마다 상태: OK → `정상 (선언 n)`, ISSUES → `⚠ 다람에 없음 n: 키…` / `⚠ 값 오류로 기본값 n: 키…`(해당 목록이 있을 때만), UNKNOWN → `알 수 없음 (구 SDK 또는 보고 없음)`. 클라이언트 0개 → `최근 5분 내 하트비트를 보낸 서비스가 없습니다`. 조회 실패 → `서비스 정책 사용 현황을 불러오지 못했습니다`.**
- [ ] **Step 3: `SystemPoliciesPage` 상단에 패널, 정책 표에 `사용 서비스` 열(`clientsUsingPolicy` 배지, 없으면 회색 `선언한 서비스 없음`). usage 조회는 페이지에서 한 번 하고 패널에 결과를 넘기는 쪽으로 바꿔도 됨(중복 요청 금지).**
- [ ] **Step 4: `MonitoringPage` SDK 클라이언트 표에 `정책 상태` 열 — 행의 `envType`이 현재 화면 `envType`과 같을 때만 `clientName`으로 매칭해 `정상` / `누락 n` / `기본값 n`(둘 다면 둘 다) / `알 수 없음`, 다른 환경 행은 `—`.**
- [ ] **Step 5: 검증** — `cd daram-admin-ui && npm run build` 성공(tsc 오류 0)
- [ ] **Step 6: Commit** — `feat(ui): show per-service policy usage on policies and monitoring pages`

---

### Task 5: 배포 승인 화면 경고

**Files:**
- Modify: `daram-admin-ui/src/utils/policyUsage.ts` (`computeDraftPolicyWarnings`)
- Create: `daram-admin-ui/src/components/PolicyRemovalWarning.tsx`
- Modify: `daram-admin-ui/src/pages/DraftPublishPage.tsx` (`ConfigDiffView` 위, 약 322행)

**Interfaces:**
- Consumes: Task 4 타입·`fetchPolicyUsage`.
- Produces: `export interface DraftPolicyWarning { clientName: string; policyKey: string; kind: 'REMOVED_BY_DRAFT' | 'ALREADY_MISSING' }`; `export function computeDraftPolicyWarnings(usage: PolicyUsageResponse, publishedJson: string | null, draftJson: string): DraftPolicyWarning[]` — Draft의 `systemPolicies[].policyKey` 집합에 없는 각 `declaredKeys` 키마다 하나; published에 있으면 REMOVED_BY_DRAFT, 아니면 ALREADY_MISSING; JSON 파싱 실패 시 `[]`; 정렬: clientName, policyKey.

- [ ] **Step 1: `computeDraftPolicyWarnings` 구현.** 테스트 러너가 없으므로 다음 케이스를 함수 위 주석 예시로 남기고 Step 4에서 브라우저 콘솔 없이 `node`로 확인한다(`npx tsx -e` 또는 임시 스크립트, 커밋하지 않음):
  - 이름 변경: published `[A]`, draft `[A2]`, declared `[A]` → `[{A, REMOVED_BY_DRAFT}]`
  - 이미 없음: published `[]`, draft `[]`, declared `[X]` → `[{X, ALREADY_MISSING}]`
  - 유지: published `[A]`, draft `[A]`, declared `[A]` → `[]`
  - 파싱 실패: draft `"{"` → `[]`
- [ ] **Step 2: `PolicyRemovalWarning` (props `{ projectKey; envType; publishedJson: string | null; draftJson: string }`) — 경고 0개면 렌더하지 않음; 있으면 Global Constraints의 제목·꼬리 문구, 행 `· {clientName}: {policyKey}  ← {이번 변경으로 삭제|이미 다람에 없음}`; 조회 실패 시 회색 한 줄 실패 문구. 배포 버튼·승인 흐름은 건드리지 않음.**
- [ ] **Step 3: `DraftPublishPage`에서 `ConfigDiffView` 위에 배치(같은 `publishedJson`/draft JSON 사용).**
- [ ] **Step 4: 검증** — Step 1 케이스 4개 기대값 일치, `npm run build` 성공
- [ ] **Step 5: Commit** — `feat(ui): warn on publish when live services lose expected policies`

---

### Task 6: 문서·포트폴리오 + 전체 빌드

**Files:**
- Modify: `docs/05-configuration-boundary.md` (§6 아래 `콘솔에서 보기` 절: 세 화면, 상태 4종 의미, 5분 기준, 값 미전송)
- Modify: `docs/04-roadmap-and-next-steps.md:60` (C안 항목 완료 표시 + 결과 한 줄)
- Modify: `PORTFOLIO.md` (§2 기능 행, §3.2.6 확장 소절 4요소, ADR 2행: "인스턴스 행 JSON 컬럼(A안)" / "배포 경고만, 차단 없음", §5 테스트 수 갱신 + 케이스 항목)

- [ ] **Step 1: 문서 갱신**
- [ ] **Step 2: 전체 검증** — `./mvnw -q install` exit 0, 테스트 수 = 287 + 신규 합계, 실패 0. `cd daram-admin-ui && npm run build` 성공. 숫자를 PORTFOLIO §5에 반영
- [ ] **Step 3: Commit** — `docs: policy usage console (config boundary option C)`

---

### Task 7: lab 롤아웃 (사용자 승인 후)

외부 푸시·배포이므로 실행 전 사용자 확인이 필요하다.

- [ ] **Step 1:** daram-admin main 푸시 → CI가 관리 API·UI 이미지 빌드, gitops 태그 갱신, ArgoCD 동기화. `kubectl -n lab rollout status deploy/daram-management-api`, `deploy/daram-admin-ui`. Flyway V9 적용 로그 확인.
- [ ] **Step 2:** 새 SDK를 반영하려면 `ysg-batch`, `ysg-api`를 재빌드: `gh workflow run ci-cd.yml -R JeongEuiSeong/ysg-batch` / `-R JeongEuiSeong/ysg-api` (코드 변경 없음, CI가 daram-admin main의 SDK로 빌드). gitops 푸시 경합 시 `gh run rerun <id> --failed`.
- [ ] **Step 3: 검증** — DB: 두 서비스 행의 `declared_policy_keys`가 각각 12개·2개 키 JSON. port-forward 후 policy-usage(DEV)가 두 서비스 `missingKeys=[]`, `fallbackKeys=[]`. 브라우저에서 정책·모니터링·배포 화면 표시 확인. 관리 API ERROR 0.
- [ ] **Step 4:** PORTFOLIO k3s 롤아웃 항목 추가, 커밋·푸시.
