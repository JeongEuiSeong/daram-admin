# 관리 서버 세션 공유 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** `daram-management-api`의 로그인 세션을 PostgreSQL(Spring Session JDBC)로 옮겨 pod 여러 대에서도 로그인·중복 로그인 차단·강제 퇴출·세션 단위 시도 제한이 정확히 동작하게 하고, HPA 최대치를 3으로 되돌린다.

**Architecture:** Spring Session JDBC가 `HttpSession`을 DB에 저장한다(즉시 저장). 사용자 이름 색인(`PRINCIPAL_NAME`)으로 `SessionControlManager`가 다른 pod의 세션을 찾아 지운다. 재인증 OTP·OTP 재발급 확인 실패 횟수는 `session_attempt_counter` 테이블에서 조건부 UPDATE 한 문장으로 원자적으로 갱신한다.

**Tech Stack:** Java 17, Spring Boot 3.5.16, spring-session-jdbc(Boot 관리 버전), Flyway, JdbcTemplate, H2(PostgreSQL 모드, 테스트), PostgreSQL 17.12(lab).

**Spec:** `docs/superpowers/specs/2026-12-22-admin-session-sharing-design.md`

## Global Constraints

- 세션 만료 15분(`server.servlet.session.timeout: 15m`, 로그인 시 `setMaxInactiveInterval(15 * 60)`), 쿠키 이름 `DARAM_SESSION_ID`, HttpOnly, SameSite=Lax — 바꾸지 않는다.
- 새 Flyway 버전은 `V13__session_sharing.sql` 하나. V1~V12는 바꾸지 않는다. H2(PostgreSQL 모드)와 PostgreSQL 17 양쪽에서 적용되어야 한다.
- `spring.session.jdbc.initialize-schema: never`, `spring.session.jdbc.flush-mode: immediate`.
- 시도 한도는 기존 상수 그대로: 재인증 `ProjectAdminService.MAX_REAUTH_OTP_FAILURES`(5), OTP 재발급 `PENDING_OTP_MAX_FAILURES`(5). 응답 코드·에러 코드·문구는 기존 그대로.
- 로그 문구 `[중복 로그인 차단]`, `[관리자 강제 퇴출]` 유지.
- 읽을 수 없는 세션 값은 어떤 속성이든 "세션 없음"으로 처리 → 401. 500 금지.
- MCP 키 요청, SDK 클라이언트 요청, `/actuator/health`는 `SPRING_SESSION` 행을 만들지 않는다.
- 시도 횟수 갱신은 요청 트랜잭션과 별개로 즉시 커밋(`Propagation.REQUIRES_NEW`).
- 커밋 트레일러 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. 푸시·PR·배포·gitops push는 사용자 요청 시에만.
- 의미 있는 작업은 PORTFOLIO.md에 반영(AGENTS.md 규칙 1).

## 계획 단계 결정 (spec 보완)

- **기존 테스트 보호:** 기존 테스트 140곳이 `MockMvc ... .session(MockHttpSession)`을 쓴다. Spring Session 필터는 `MockHttpSession`을 무시하고 쿠키로만 세션을 찾으므로, 그대로 켜면 이 테스트들이 모두 깨진다. 그래서 `src/test/resources/application.yml`에서 `spring.autoconfigure.exclude: org.springframework.boot.autoconfigure.session.SessionAutoConfiguration`으로 기본을 끄고, 세션 공유를 검증하는 테스트만 `@SpringBootTest(properties = "spring.autoconfigure.exclude=")`로 켠다.
- 따라서 `SessionControlManager`는 `ObjectProvider<FindByIndexNameSessionRepository<? extends Session>>`을 받아, 저장소가 있으면 색인 기반으로, 없으면(Spring Session이 꺼진 테스트) 기존 메모리 맵으로 동작한다. 운영(`local`, `k8s`)에서는 항상 저장소가 있다.
- **시도 횟수 테이블은 FK 없이** 둔다(spec §4의 대안 경로). Spring Session이 꺼진 테스트에서는 `MockHttpSession` ID가 `SPRING_SESSION`에 없어 FK가 실패하기 때문이다. 대신 `SessionAttemptCounterCleanup`이 10분마다 `SPRING_SESSION`에 없는 `session_id` 행을 지운다(Spring Session JDBC가 켜져 있을 때만).
- 비밀번호 변경은 `changeSessionId()`로 세션 ID를 바꾸므로 그 세션의 시도 횟수는 0부터 다시 센다. 비밀번호 변경 자체가 현재 비밀번호 확인을 요구하고 감사 로그가 남으므로 허용한다.

## Review Focus

- 비밀번호 변경(`changeSessionId`) 뒤 다른 pod에서도 같은 쿠키로 로그인이 유지되고, 이전 세션 ID는 401이어야 한다 → Task 3 테스트.
- 로그인 1단계(비밀번호)를 pod A에서, 2단계(OTP)를 pod B에서 해도 로그인되어야 한다 → Task 3 테스트.
- 저장된 세션의 만료가 15분(`MAX_INACTIVE_INTERVAL = 900`)이어야 한다 → Task 2 테스트.
- 배포 전 형식의 세션 값(역직렬화 불가)을 가진 쿠키 → 401, 500 아님 → Task 2 테스트.
- 두 pod에 병렬로 재인증 OTP 실패 요청을 보내도 검증 5회·잠금 감사 로그 1건 → Task 4 테스트.

---

### Task 1: 세션 값 직렬화

**Files:**
- Modify: `daram-management-api/src/main/java/com/daram/admin/management/dto/AuthDto.java`
- Test: `daram-management-api/src/test/java/com/daram/admin/management/security/session/SessionValueSerializationTest.java`

**Interfaces:**
- Produces: `AuthDto.LoginSuccessResponse implements Serializable`, `AuthDto.MenuPermissionDto implements Serializable`(둘 다 `private static final long serialVersionUID = 1L;`). 그 안의 필드 타입도 모두 직렬화 가능.

- [ ] **Step 1: 실패하는 테스트 작성** — `@SpringBootTest`. 시드된 모든 사용자에 대해 `authService.buildSessionUser(user)` 결과를 `ObjectOutputStream`으로 쓰고 다시 읽어 `assertThat(restored).isEqualTo(original)`(Lombok `@Data` equals) — 테스트 이름 `buildSessionUser_결과는_모든_시드_사용자에_대해_직렬화_왕복된다`.
- [ ] **Step 2: 실행해 실패 확인** — Run: `./mvnw -pl daram-management-api test -Dtest=SessionValueSerializationTest` / Expected: FAIL `NotSerializableException: ...LoginSuccessResponse`
- [ ] **Step 3: 구현** — 두 DTO에 `Serializable`과 `serialVersionUID` 추가. 필드의 컬렉션이 직렬화 불가(예: 일부 불변 뷰)면 빌더에서 `new ArrayList<>`/`new HashMap<>` 복사로 바꾼다.
- [ ] **Step 4: 실행해 통과 확인** — 같은 명령 / Expected: PASS
- [ ] **Step 5: 세션 값 직접 변경 점검** — `grep -rn "getAttribute(" daram-management-api/src/main/java`로 꺼낸 객체를 바꾸고 `setAttribute`하지 않는 곳이 `ReauthGuard` 외에 없는지 확인(있으면 `setAttribute` 재호출 추가, 리포트에 기록). `ReauthGuard`는 Task 4에서 바꾼다.
- [ ] **Step 6: 커밋** — `git commit -m "feat(session): make session values serializable"`

### Task 2: Spring Session JDBC 기반 구성

**Files:**
- Modify: `daram-management-api/pom.xml` (`org.springframework.session:spring-session-jdbc`, 버전 생략)
- Create: `daram-management-api/src/main/resources/db/migration/V13__session_sharing.sql`
- Modify: `daram-management-api/src/main/resources/application.yml`
- Create: `daram-management-api/src/main/java/com/daram/admin/management/security/session/SessionStoreConfig.java`
- Modify: `daram-management-api/src/test/resources/application.yml`
- Test: `daram-management-api/src/test/java/com/daram/admin/management/security/session/SpringSessionStoreTest.java`

**Interfaces:**
- Produces: 테이블 `SPRING_SESSION`, `SPRING_SESSION_ATTRIBUTES`(spring-session-jdbc jar의 `org/springframework/session/jdbc/schema-postgresql.sql` 그대로), `session_attempt_counter(session_id VARCHAR(100) NOT NULL, purpose VARCHAR(30) NOT NULL, attempts INT NOT NULL DEFAULT 0, locked BOOLEAN NOT NULL DEFAULT FALSE, updated_at TIMESTAMP NOT NULL, PRIMARY KEY (session_id, purpose))` — FK 없음.
- Produces: 빈 이름 `springSessionConversionService`(`GenericConversionService`) — `byte[] → Object` 역직렬화 실패 시 예외 대신 `null`을 돌려주고 WARN 로그 1줄(세션 ID·속성 값은 로그에 넣지 않음). `Object → byte[]`는 기본 `SerializingConverter`.
- Produces: 테스트 기본 설정은 Spring Session 꺼짐. 켜려면 `@SpringBootTest(properties = "spring.autoconfigure.exclude=")`.

- [ ] **Step 1: 실패하는 테스트 작성** — `SpringSessionStoreTest`(`@SpringBootTest(webEnvironment = RANDOM_PORT, properties = "spring.autoconfigure.exclude=")`, 실제 HTTP 클라이언트로 쿠키 사용). 로그인은 실제 2단계 흐름(`/api/v1/auth/login` → `/api/v1/auth/verify-otp` 등 실제 경로는 `AuthController`에서 확인, OTP는 DB의 사용자 시크릿으로 `TotpUtil.generateCurrentCode`)으로 하는 헬퍼를 이 클래스 또는 `support/` 아래에 둔다. 테스트:
  - `로그인하면_세션이_DB에_저장되고_쿠키_속성이_유지된다`: `Set-Cookie`에 `DARAM_SESSION_ID`, `HttpOnly`, `SameSite=Lax`; `SPRING_SESSION`에 행 1개, `MAX_INACTIVE_INTERVAL = 900`, `PRINCIPAL_NAME`은 이 Task에서는 검사하지 않음.
  - `읽을_수_없는_세션_값이면_401이다`: 로그인 후 `UPDATE SPRING_SESSION_ATTRIBUTES SET ATTRIBUTE_BYTES = ?`(임의 바이트 `{1,2,3}`)로 덮고 `GET /api/v1/auth/session` → 401.
  - `MCP_키_요청과_SDK_요청과_health는_세션을_만들지_않는다`: 세션 행 수를 센 뒤 쿠키 없이 `/actuator/health`, MCP 경로(`/api/v1/mcp/projects`, 아무 `dmk_` 형식 Bearer), SDK 경로(기존 `SdkClientAuthFilterTest`가 쓰는 경로) 호출 → 행 수 변화 0.
- [ ] **Step 2: 실행해 실패 확인** — Run: `./mvnw -pl daram-management-api test -Dtest=SpringSessionStoreTest` / Expected: FAIL (`SPRING_SESSION` 테이블 없음 또는 행 0)
- [ ] **Step 3: 구현** — 의존성, V13, `application.yml`에 `spring.session.jdbc.initialize-schema: never`·`flush-mode: immediate`, `SessionStoreConfig`의 변환 서비스, 테스트 `application.yml`에 autoconfigure exclude. `application-k8s.yml`·`application-local.yml`에서 Spring Session이 꺼져 있지 않은지 확인.
- [ ] **Step 4: 실행해 통과 확인** — 같은 명령 / Expected: PASS 3/3
- [ ] **Step 5: 전체 테스트** — Run: `./mvnw -pl daram-management-api test` / Expected: 기존 598 + 신규 모두 통과, 실패 0
- [ ] **Step 6: 커밋** — `git commit -m "feat(session): store sessions in database with Spring Session JDBC"`

### Task 3: 여러 대에서의 중복 로그인 차단·강제 퇴출

**Files:**
- Modify: `daram-management-api/src/main/java/com/daram/admin/management/security/session/SessionControlManager.java`
- Modify: `daram-management-api/src/main/java/com/daram/admin/management/service/AuthService.java`
- Create: `daram-management-api/src/test/java/com/daram/admin/management/support/TwoInstanceCluster.java`
- Test: `daram-management-api/src/test/java/com/daram/admin/management/security/session/MultiInstanceSessionTest.java`

**Interfaces:**
- Consumes: Task 2의 테이블·설정, 로그인 헬퍼.
- Produces: `SessionControlManager(ObjectProvider<FindByIndexNameSessionRepository<? extends Session>> repository)`; 공개 메서드는 유지 — `void registerSession(String username, HttpSession newSession)`(새 세션에 `FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME = username`을 넣고, 그 사용자의 다른 세션 모두 `deleteById`), `void forceExpireUser(String username)`(모두 삭제), `void removeSession(String username)`(저장소가 있으면 아무것도 하지 않음 — 로그아웃의 `invalidate()`가 지운다).
- Produces: `TwoInstanceCluster` — 같은 H2 DB(`jdbc:h2:mem:cluster-<uuid>;DB_CLOSE_DELAY=-1;MODE=PostgreSQL`)를 공유하는 애플리케이션 컨텍스트 2개를 `SpringApplicationBuilder`로 랜덤 포트에 띄운다(`spring.autoconfigure.exclude=` 포함, 두 번째 컨텍스트는 시드 끔). `String baseUrl(int i)`, `<T> T bean(int i, Class<T>)`, `JdbcTemplate jdbc()`, `close()`. Task 4도 쓴다.

- [ ] **Step 1: 실패하는 테스트 작성** — `MultiInstanceSessionTest`(쿠키를 직접 들고 두 인스턴스를 번갈아 호출):
  - `A에서_로그인하면_B에서도_로그인_상태다`: A 로그인 → B `GET /api/v1/auth/session` 200.
  - `1단계는_A_2단계는_B에서_해도_로그인된다`.
  - `같은_사용자가_B에서_다시_로그인하면_A의_세션은_401이다`.
  - `관리자가_B에서_계정을_잠그면_A의_세션은_401이다`: `AuthService`의 잠금 경로(`forceExpireUser`를 부르는 관리자 API, `AuthController`에서 확인) 사용.
  - `B에서_사용자를_삭제하면_A의_그_사용자_세션은_401이다`.
  - `A에서_로그아웃하면_B에서도_401이다`.
  - `A에서_비밀번호를_바꾸면_새_쿠키로_B에서_200_이전_쿠키는_401이다`.
  - `같은_사용자가_두_인스턴스에서_동시에_로그인하면_살아남는_세션은_하나다`: 두 스레드가 `CountDownLatch`로 동시에 2단계를 보낸다. OTP 재사용 금지(`recordOtpUse`) 때문에 두 요청은 `TotpUtil` 검증 창(±1 스텝) 안의 서로 다른 코드를 쓴다(이전 스텝과 현재 스텝 코드). 둘 다 200이면 두 쿠키 중 정확히 하나만 `/api/v1/auth/session` 200, `SPRING_SESSION`에서 그 사용자의 `PRINCIPAL_NAME` 행 1개. 한쪽이 OTP로 거부되면 테스트 의미가 없으므로 둘 다 200임을 먼저 단언한다.
- [ ] **Step 2: 실행해 실패 확인** — Run: `./mvnw -pl daram-management-api test -Dtest=MultiInstanceSessionTest` / Expected: 중복 로그인·잠금·삭제·동시 로그인 테스트 FAIL(다른 인스턴스 세션이 200으로 남음). 첫 두 테스트는 Task 2 덕분에 이미 통과할 수 있다.
- [ ] **Step 3: 구현** — `SessionControlManager`를 위 인터페이스대로. `AuthService.verifyOtpAndCompleteLogin`과 `changeMyPassword`에서 `registerSession` 직전에 `userRepository.findByIdForUpdate(user.getId())`로 사용자 행을 잠근다(같은 트랜잭션 안, 커밋까지 유지). `deleteUser`의 `removeSession` 호출을 `forceExpireUser`로 바꾼다.
- [ ] **Step 4: 실행해 통과 확인** — 같은 명령 / Expected: PASS 8/8
- [ ] **Step 5: 전체 테스트** — Run: `./mvnw -pl daram-management-api test` / Expected: 실패 0 (메모리 맵 경로로 도는 기존 `AuthServiceTest` 등 포함)
- [ ] **Step 6: 커밋** — `git commit -m "feat(session): enforce single login and force expiry across instances"`

### Task 4: 세션 단위 시도 횟수 DB 원자 갱신

**Files:**
- Create: `daram-management-api/src/main/java/com/daram/admin/management/security/session/AttemptPurpose.java`
- Create: `daram-management-api/src/main/java/com/daram/admin/management/security/session/SessionAttemptCounter.java`
- Create: `daram-management-api/src/main/java/com/daram/admin/management/security/session/SessionAttemptCounterCleanup.java`
- Modify: `daram-management-api/src/main/java/com/daram/admin/management/controller/ProjectAdminController.java`
- Modify: `daram-management-api/src/main/java/com/daram/admin/management/service/AuthService.java`
- Test: `daram-management-api/src/test/java/com/daram/admin/management/security/session/SessionAttemptCounterTest.java`
- Test: `daram-management-api/src/test/java/com/daram/admin/management/security/session/MultiInstanceReauthLimitTest.java`

**Interfaces:**
- Consumes: Task 2의 `session_attempt_counter`, Task 3의 `TwoInstanceCluster`.
- Produces: `enum AttemptPurpose { REAUTH_OTP, OTP_REISSUE }`.
- Produces: `@Component SessionAttemptCounter(JdbcTemplate)`, 모든 메서드 `@Transactional(propagation = REQUIRES_NEW)`, 각 상태 전이는 조건부 UPDATE 한 문장 + 영향 행 수:
  - `boolean reserve(String sessionId, AttemptPurpose p, int max)` — 행이 없으면 `INSERT ... ON CONFLICT (session_id, purpose) DO NOTHING`(H2에서 안 되면 `MERGE`로 바꾸고 리포트에 기록) 후 `UPDATE ... SET attempts = attempts + 1 WHERE ... AND locked = FALSE AND attempts < max` → 1행이면 true.
  - `void release(String sessionId, AttemptPurpose p)` — `attempts > 0`일 때만 -1.
  - `void reset(String sessionId, AttemptPurpose p)` — `attempts = 0`(locked는 그대로).
  - `boolean lockIfExhausted(String sessionId, AttemptPurpose p, int max)` — `attempts >= max AND locked = FALSE`일 때만 `locked = TRUE` → 1행이면 true.
  - `int recordFailure(String sessionId, AttemptPurpose p)` — 행 보장 후 `attempts + 1`, 갱신된 값을 돌려준다(같은 트랜잭션 안에서 UPDATE 후 SELECT; 행 잠금이 걸려 있으므로 원자적).
  - `void clear(String sessionId, AttemptPurpose p)` — 행 삭제.
- Produces: `SessionAttemptCounterCleanup` — `@Scheduled(fixedDelay = 600_000)`, `DELETE FROM session_attempt_counter WHERE session_id NOT IN (SELECT SESSION_ID FROM SPRING_SESSION)`. `FindByIndexNameSessionRepository` 빈이 없으면(테스트 기본) 아무것도 하지 않는다.

- [ ] **Step 1: 실패하는 테스트 작성**
  - `SessionAttemptCounterTest`(`@SpringBootTest`): `reserve는_한도까지만_true다`(5번 true, 6번째 false); `release는_0_아래로_내려가지_않는다`; `lockIfExhausted는_한도에서_정확히_한_번_true다`; `잠긴_뒤에는_reset해도_reserve가_false다`; `병렬_reserve_20개_중_true는_정확히_5개다`(스레드 20개, `CountDownLatch`); `요청_트랜잭션이_롤백돼도_reserve는_남는다`(`TransactionTemplate` 안에서 reserve 후 예외 → 밖에서 6번째까지 세어 남은 횟수 4); `recordFailure는_1부터_증가값을_돌려준다`; `cleanup은_세션이_없는_행만_지운다`(Spring Session 켠 컨텍스트에서 실제 세션 1개와 가짜 ID 1개).
  - `MultiInstanceReauthLimitTest`(`TwoInstanceCluster`): SUPER_ADMIN으로 로그인한 같은 쿠키로 A·B에 틀린 OTP 영구 삭제 요청을 병렬 10개 → 423 `REAUTH_OTP_LOCKOUT`/409 응답 수와 상관없이 `verifyOtpForReauth` 실제 호출 수 ≤ 5(감사 로그 `REAUTH_OTP_FAILED` 류 또는 409 응답 수로 측정 — 기존 `ProjectAdminControllerTest`의 동시성 테스트(`p-conc`) 측정 방식을 따른다), `REAUTH_OTP_LOCKOUT` 감사 로그 정확히 1건, 이후 같은 쿠키는 401. 또 OTP 재발급: A에서 시작, A·B 번갈아 틀린 코드 5번 → 5번째에 "새 OTP 번호를 5번 틀렸습니다. 처음부터 다시 진행하세요."
- [ ] **Step 2: 실행해 실패 확인** — Run: `./mvnw -pl daram-management-api test -Dtest='SessionAttemptCounterTest,MultiInstanceReauthLimitTest'` / Expected: 컴파일 실패 또는 FAIL(클래스 없음, 다중 인스턴스에서 5회 초과)
- [ ] **Step 3: 구현** — `SessionAttemptCounter`, `AttemptPurpose`, `SessionAttemptCounterCleanup`. `ProjectAdminController`에서 `ReauthGuard` 내부 클래스와 `WebUtils.getSessionMutex` 사용을 지우고, 같은 흐름(reserve → 실행 → 성공 시 reset / `ReauthOtpException`이면 lockIfExhausted → true면 감사 로그+세션 파기 / 그 밖의 `RuntimeException`이면 release)을 `counter.xxx(session.getId(), REAUTH_OTP, ReauthGuard 한도 상수)`로. 상수는 `ProjectAdminService.MAX_REAUTH_OTP_FAILURES`를 직접 쓴다. `AuthService`의 OTP 재발급: 시작 시 `clear(id, OTP_REISSUE)`(세션 속성 `PENDING_OTP_FAILURES` 제거), 확인 실패 시 `recordFailure` 값으로 기존 판단·문구 유지, `clearPendingOtp`에서 `clear`.
- [ ] **Step 4: 실행해 통과 확인** — 같은 명령 / Expected: PASS
- [ ] **Step 5: 전체 테스트** — Run: `./mvnw -pl daram-management-api test` / Expected: 실패 0 (기존 `ProjectAdminControllerTest`의 `p-brute`, `p-conc` 포함)
- [ ] **Step 6: 커밋** — `git commit -m "feat(session): atomic per-session attempt limits in database"`

### Task 5: 문서와 전체 검증

**Files:**
- Modify: `PORTFOLIO.md`, `README.md`(테스트 개수 줄), `docs/2026-12-13-관리서버-다중-인스턴스-로그아웃.md`(남은 할 일 → 완료, 해결 방식 요약)

- [ ] **Step 1: 전체 테스트** — Run: `./mvnw -T 1C test` (저장소 루트) / Expected: 5개 모듈 모두 실패 0. 모듈별 개수를 기록.
- [ ] **Step 2: PORTFOLIO.md** — 기능 목록 행(세션 공유), 심층 분석 4요소(문제: pod 메모리 세션으로 다중 인스턴스 로그아웃 / 설계: Spring Session JDBC, 색인 기반 중복 로그인·강제 퇴출, 즉시 저장+사용자 행 잠금, 조건부 UPDATE 시도 제한 / 기술 / 장애 대응: 역직렬화 실패 401, 롤백과 무관한 시도 횟수, 고아 행 정리), ADR(Redis·sticky 대신 JDBC, 시도 횟수 DB 원자 갱신, 상한 = min(DB 연결 여유 ÷ 풀 크기, 노드 메모리)), 검증 결과(테스트 개수). "배포 시 1회 재로그인" 명시. lab 검증 결과 칸은 Task 6 뒤 채운다고 표시.
- [ ] **Step 3: README 테스트 개수, 원인 문서 갱신**
- [ ] **Step 4: 커밋** — `git commit -m "docs: record admin session sharing in portfolio"`

### Task 6: lab 검증과 HPA 복원 (사용자 확인 단계)

각 단계는 사용자 요청·승인 후에만 진행한다. 구현자는 여기서 멈추고 보고한다.

- [ ] **Step 1: V13 PostgreSQL 검증** — 이전 V12 때처럼 lab 임시 네임스페이스에 PostgreSQL 17 pod(node01 피함, emptyDir, runAsUser 999·fsGroup 999·appArmor Unconfined, `PGDATA=/var/lib/postgresql/data/pg`)를 띄워 V1~V13 적용, `SessionAttemptCounterTest`와 `MultiInstanceSessionTest`를 그 DB로 실행, 끝나면 네임스페이스 삭제.
- [ ] **Step 2: 푸시·PR** — 사용자 요청 시. PR 본문에 "배포 시 기존 세션 1회 재로그인" 명시.
- [ ] **Step 3: lab 다중 pod 확인** — 병합·배포 뒤 pod 2대 이상을 띄우는 방법(일시적 `minReplicas` 상향 등)을 사용자에게 확인받고, 사용자가 브라우저로 로그인 유지·다른 pod 강제 퇴출을 확인. 관리 서버 로그 ERROR 0 확인.
- [ ] **Step 4: HPA 복원** — daram-gitops `apps/daram-admin/base/daram-management-api/hpa.yaml`의 `maxReplicas: 1` → `3`, 임시 주석 삭제. gitops push는 사용자 요청 시.
- [ ] **Step 5: PORTFOLIO 검증 결과 갱신과 메모리 정리** — lab 결과 기록, `admin-session-sharing-todo` 메모리 삭제·MEMORY.md 줄 제거.
