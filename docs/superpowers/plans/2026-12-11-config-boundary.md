# 설정 경계(k8s ↔ 다람) 정의 및 SDK 강제 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 설정 위치 기준을 문서화하고, SDK가 기동 시 경계 위반을 검사·정책을 선언형으로 읽게 하며, ysg-batch·ysg-api·sample-receiver를 기준에 맞게 옮긴다.

**Architecture:** SDK 스타터에 (1) 타입 있는 정책 선언 `DaramPolicy<T>`·`DaramPolicyCatalog`와 이를 읽는 `SystemPolicyClient.get()`, (2) 배포 환경에서 환경별 부트스트랩 값의 출처를 검사하는 `ConfigBoundaryVerifier`, (3) 스냅샷 대조와 기동 요약 로그 `PolicyReconciler`를 추가한다. 상태는 로그로만 노출하고 관리 API·UI는 바꾸지 않는다. 소비 서비스는 정책 키·기본값·범위를 카탈로그 한 곳으로 옮기고, 환경별 값은 gitops overlay env로 옮긴다.

**Tech Stack:** Java 17(소비 서비스)/21(빌드 JDK), Spring Boot 3.3 `ConfigurationPropertySources`·`Origin`, Jackson, JUnit 5·AssertJ·Mockito, Kustomize strategic merge patch.

**Spec:** `docs/superpowers/specs/2026-12-11-config-boundary-design.md`

## Global Constraints

- 노출은 **로그로만**. Actuator `HealthIndicator`를 만들지 않고 SDK pom에 actuator 의존성을 추가하지 않는다.
- 로그에는 **키 이름·출처만**, 설정·정책 **값은 남기지 않는다**(특히 client-key).
- 정책 누락·검증 실패는 **경고 + 코드 기본값**이며 절대 기동 실패·예외가 아니다. 기동 실패는 STRICT 경계 위반과 카탈로그 선언 충돌뿐.
- 값 해석 순서: 스냅샷 `currentValue` → 스냅샷 `defaultValue` → 코드 선언 기본값. "fallback 사용"은 코드 기본값을 쓴 경우만.
- 기존 `getString/getInt/getDouble/getBoolean/getJson(key, default)`는 `@Deprecated`로 남기고 **반환 동작 불변**.
- 경계 검사 대상 프로퍼티: `daram.sdk.env-type`, `daram.sdk.management-url`, `daram.sdk.client-key`. `project-key`는 대상 아님.
- 모드 `daram.sdk.config-boundary.mode` = `OFF|WARN|STRICT`, 기본 `WARN`. 배포 판별: `daram.sdk.config-boundary.deployed`(Boolean, 미설정 시 환경 변수 `KUBERNETES_SERVICE_HOST` 존재 여부). 배포가 아니면 검사하지 않는다.
- 표준 환경 변수: `DARAM_SDK_ENV_TYPE`, `DARAM_SDK_MANAGEMENT_URL`, `DARAM_SDK_CLIENT_KEY`, `DARAM_SDK_CONFIG_BOUNDARY_MODE`.
- 소비 서비스 이전은 **동작 불변 리팩터링**: 각 정책의 키·기본값·범위·호출부 보정(`Math.max(1, …)` 등)을 그대로 보존한다.
- 외부 저장소(ysg-batch, ysg-api, daram-gitops) **푸시·배포는 사용자 승인 후** 컨트롤러가 수행한다. 서브에이전트는 로컬 커밋까지만.
- 빌드: `export JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home`. 소비 서비스는 `daram-admin`에서 `./mvnw -q install -DskipTests` 후 새 SDK(`1.0.0-SNAPSHOT`)로 빌드.
- AGENTS.md: 의미 있는 변경은 `PORTFOLIO.md` 갱신(기능 목록, 심층 분석, ADR, QA 수치).

## Review Focus

1. 운영 pod에서 env가 이미 정상 주입된 경우(예: `DARAM_SDK_CLIENT_KEY`가 relaxed binding으로 들어옴) → 위반이 아니어야 한다(STRICT 전환 시 정상 서비스가 죽는 최악의 경우). → Task 4 `envVarViaRelaxedBindingIsNotAViolation`.
2. 요청 경로에서 매번 `get()`을 부르는 ysg-api CORS → 스냅샷 버전이 같으면 재파싱·재검증하지 않고, WARN이 요청마다 반복되지 않아야 한다. → Task 3 `resolutionIsCachedPerSnapshotVersion`, `invalidValueWarnsOncePerSnapshotVersion`.
3. 스냅샷이 아직 없을 때(다람 미연결 첫 기동) → 모든 선언 정책이 코드 기본값으로 동작하고 예외 없이 요약 로그에 `snapshotVersion=none`. → Task 5 `noSnapshotUsesFallbackForAllDeclared`.
4. 스냅샷 갱신 리스너가 예외를 던져도 스냅샷 저장·다른 리스너는 계속 동작. → Task 5 `listenerFailureDoesNotBreakSnapshotUpdate`.
5. CORS 목록에 형식이 틀린 항목이 섞인 정책 → 틀린 항목만 버리고 나머지를 쓰며, 전부 틀리면 기본 목록. → Task 2 `stringListDropsInvalidElements`, `stringListAllInvalidFallsBack`.

---

### Task 1: 경계 기준 문서

**Files:**
- Create: `docs/05-configuration-boundary.md`
- Modify: `docs/04-roadmap-and-next-steps.md`(C안 후속 항목), `docs/README.md`(문서 목록), `README.md`(문서 링크가 있으면 추가)

**Interfaces:** Produces: 다른 Task 문서가 링크할 `docs/05-configuration-boundary.md`.

- [ ] **Step 1: `docs/05-configuration-boundary.md` 작성** — 스펙 §3(판단 질문 2개, k8s/다람/이미지 yml 분류, 정책 기본값 규칙, 비밀값 정리)을 운영자용으로 옮기고 다음을 포함: 표준 환경 변수 4개와 예시 Deployment env 조각, `config-boundary.mode` 3단계와 WARN→STRICT 전환 절차, 정책 선언 예시(`DaramPolicy.ofInt("APT_API_NUM_OF_ROWS", 1000)`, `DaramPolicyCatalog.of(...)` 빈 등록), 기동 요약 로그 읽는 법(`kubectl logs … | grep "Daram 설정"`), 판단 예시 표(DB 비밀번호=k8s, 외부 API 키=다람, 락 TTL=이미지 yml, CORS 출처=다람 정책, env-type=k8s, project-key=이미지 yml).
- [ ] **Step 2: roadmap에 C안 기록** — `docs/04-roadmap-and-next-steps.md`에 "서비스별 기대 정책 누락 관리 콘솔 표시(설정 경계 C안): 하트비트로 선언 정책 목록 전송 → 관리 콘솔에 누락 표시, 관리 API·UI·마이그레이션 포함. B안 완료 후 착수" 항목 추가.
- [ ] **Step 3: 목록 갱신** — `docs/README.md` 문서 목록에 05 추가.
- [ ] **Step 4: Commit**

```bash
git add docs/05-configuration-boundary.md docs/04-roadmap-and-next-steps.md docs/README.md README.md
git commit -m "docs: configuration boundary between k8s and daram"
```

---

### Task 2: `DaramPolicy<T>` 선언·해석

**Files:**
- Create: `daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/policy/DaramPolicy.java`
- Create: `daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/policy/PolicyResolution.java`
- Test: `daram-sdk-spring-boot-starter/src/test/java/com/daram/admin/sdk/policy/DaramPolicyTest.java`

**Interfaces:**
- Produces:
  - `public final class DaramPolicy<T>` (불변). 팩토리: `ofString(String key, String fallback)`, `ofInt(String key, int fallback)`, `ofLong(String key, long fallback)`, `ofDouble(String key, double fallback)`, `ofBoolean(String key, boolean fallback)`, `ofDurationSeconds(String key, Duration fallback)`, `<E extends Enum<E>> ofEnum(String key, Class<E> type, E fallback)`, `ofStringList(String key, List<String> fallback)`, `<J> ofJson(String key, Class<J> type, J fallback)`.
  - 수식자(새 인스턴스 반환): `DaramPolicy<T> range(long min, long max)` — Int/Long/Double/DurationSeconds만, 그 외 `IllegalStateException`; `DaramPolicy<T> elementPattern(String regex)` — StringList만, 그 외 `IllegalStateException`.
  - 접근자: `String key()`, `T fallback()`.
  - `PolicyResolution<T> resolve(String raw, ObjectMapper mapper)`.
  - `boolean sameDeclaration(DaramPolicy<?> other)` — key·타입·fallback·range·pattern이 모두 같으면 true.
  - `public record PolicyResolution<T>(T value, boolean usedFallback, Reason reason, List<String> droppedElements)` + `public enum Reason { OK, MISSING, INVALID, OUT_OF_RANGE }`. `droppedElements`는 StringList에서 버린 항목 자체를 담는다(테스트용). 로그에는 개수만 쓴다.
- 해석 규칙(스펙 §5.2, §8.3): raw가 null이거나 trim 후 빈 문자열 → fallback/`MISSING`. 문자열은 trim. 파싱 실패 → fallback/`INVALID`. 범위 밖 → fallback/`OUT_OF_RANGE`(경계 포함). Boolean은 대소문자 무시 `true`/`false`만, 그 외 `INVALID`. Enum은 대소문자 무시 이름 일치. StringList는 `,` 분리·trim·빈 항목 제거, `elementPattern`이 있으면 불일치 항목을 버리고 `droppedElements`에 담음(`OK`), 남는 게 없으면 fallback/`INVALID`. JSON은 `mapper.readValue(raw, type)`. key가 null/blank면 팩토리에서 `IllegalArgumentException`.

- [ ] **Step 1: 실패 테스트 작성** (`DaramPolicyTest`)

```java
ObjectMapper m = new ObjectMapper();
@Test void intParsesAndTrims() { assertThat(DaramPolicy.ofInt("K", 7).resolve(" 42 ", m)).isEqualTo(new PolicyResolution<>(42, false, Reason.OK, List.of())); }
@Test void missingOrBlankUsesFallback() {
  assertThat(DaramPolicy.ofInt("K", 7).resolve(null, m).value()).isEqualTo(7);
  assertThat(DaramPolicy.ofInt("K", 7).resolve("  ", m).reason()).isEqualTo(Reason.MISSING); }
@Test void unparsableIsInvalid() { var r = DaramPolicy.ofInt("K", 7).resolve("abc", m); assertThat(r.value()).isEqualTo(7); assertThat(r.usedFallback()).isTrue(); assertThat(r.reason()).isEqualTo(Reason.INVALID); }
@Test void rangeIsInclusive() { var p = DaramPolicy.ofInt("K", 20).range(1, 1000);
  assertThat(p.resolve("1", m).value()).isEqualTo(1); assertThat(p.resolve("1000", m).value()).isEqualTo(1000);
  assertThat(p.resolve("0", m).reason()).isEqualTo(Reason.OUT_OF_RANGE); assertThat(p.resolve("1001", m).value()).isEqualTo(20); }
@Test void rangeOnNonNumericThrows() { assertThatThrownBy(() -> DaramPolicy.ofString("K", "a").range(1, 2)).isInstanceOf(IllegalStateException.class); }
@Test void booleanIsStrict() { assertThat(DaramPolicy.ofBoolean("K", false).resolve("TRUE", m).value()).isTrue(); assertThat(DaramPolicy.ofBoolean("K", false).resolve("yes", m).reason()).isEqualTo(Reason.INVALID); }
@Test void enumIsCaseInsensitive() { assertThat(DaramPolicy.ofEnum("K", TimeUnit.class, TimeUnit.SECONDS).resolve("minutes", m).value()).isEqualTo(TimeUnit.MINUTES); }
@Test void durationSeconds() { assertThat(DaramPolicy.ofDurationSeconds("K", Duration.ofSeconds(5)).resolve("90", m).value()).isEqualTo(Duration.ofSeconds(90)); }
@Test void stringListDropsInvalidElements() { var p = DaramPolicy.ofStringList("K", List.of("http://d")).elementPattern("^https?://[^/\\s]+$");
  var r = p.resolve("http://a, bad/x ,https://b,", m);
  assertThat(r.value()).containsExactly("http://a", "https://b"); assertThat(r.usedFallback()).isFalse(); assertThat(r.droppedElements()).containsExactly("bad/x"); }
@Test void stringListAllInvalidFallsBack() { var p = DaramPolicy.ofStringList("K", List.of("http://d")).elementPattern("^https?://[^/\\s]+$");
  var r = p.resolve("nope, x", m); assertThat(r.value()).containsExactly("http://d"); assertThat(r.reason()).isEqualTo(Reason.INVALID); }
@Test void jsonParses() { record Cfg(int a) {} assertThat(DaramPolicy.ofJson("K", Cfg.class, new Cfg(0)).resolve("{\"a\":3}", m).value()).isEqualTo(new Cfg(3)); }
@Test void sameDeclarationComparesConstraints() {
  assertThat(DaramPolicy.ofInt("K", 1).range(0, 5).sameDeclaration(DaramPolicy.ofInt("K", 1).range(0, 5))).isTrue();
  assertThat(DaramPolicy.ofInt("K", 1).sameDeclaration(DaramPolicy.ofInt("K", 2))).isFalse();
  assertThat(DaramPolicy.ofInt("K", 1).sameDeclaration(DaramPolicy.ofLong("K", 1L))).isFalse(); }
@Test void blankKeyRejected() { assertThatThrownBy(() -> DaramPolicy.ofInt(" ", 1)).isInstanceOf(IllegalArgumentException.class); }
```

- [ ] **Step 2: 실패 확인** — Run: `./mvnw -q -pl daram-sdk-spring-boot-starter test -Dtest=DaramPolicyTest` Expected: 컴파일 실패(`DaramPolicy` 없음).
- [ ] **Step 3: `DaramPolicy`, `PolicyResolution` 구현** — 타입별 파서를 내부 `Function<String,T>`로 보관하고 제약(min/max/pattern)을 필드로 둔다. `sameDeclaration`은 이 필드들과 값 타입 식별자 비교.
- [ ] **Step 4: 통과 확인** — 같은 명령, Expected: PASS.
- [ ] **Step 5: Commit** — `git commit -m "feat(sdk): typed DaramPolicy declarations with validation"`

---

### Task 3: `DaramPolicyCatalog` + `SystemPolicyClient.get()`

**Files:**
- Create: `daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/policy/DaramPolicyCatalog.java`
- Create: `daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/policy/PolicyReport.java`
- Modify: `daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/policy/SystemPolicyClient.java`
- Modify: `daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/config/DaramAutoConfiguration.java` (`systemPolicyClient` 빈)
- Test: `daram-sdk-spring-boot-starter/src/test/java/com/daram/admin/sdk/policy/SystemPolicyClientTest.java`

**Interfaces:**
- Consumes: Task 2 `DaramPolicy<T>`, `PolicyResolution<T>`.
- Produces:
  - `public final class DaramPolicyCatalog`: `static DaramPolicyCatalog of(DaramPolicy<?>... policies)`, `static DaramPolicyCatalog of(Collection<? extends DaramPolicy<?>> policies)`, `List<DaramPolicy<?>> policies()`. 같은 카탈로그 안 같은 key가 `sameDeclaration`이 아니면 `IllegalArgumentException`(같으면 하나로).
  - `SystemPolicyClient(LocalSnapshotStore store, ObjectMapper mapper, List<DaramPolicyCatalog> catalogs)` — 카탈로그 간 같은 key가 `sameDeclaration`이 아니면 `IllegalStateException`(메시지에 key 포함). 기존 2-인자 생성자는 빈 목록으로 위임해 유지.
  - `public <T> T get(DaramPolicy<T> policy)` — raw = 스냅샷 정책 `currentValue` ?: `defaultValue`(기존 `getString` 로직과 동일), `policy.resolve(raw, mapper)`. 결과를 `(key, snapshotVersion)` 기준으로 캐시(버전 바뀌면 재계산, 스냅샷 없음은 버전 `null`로 취급). `INVALID`/`OUT_OF_RANGE`면 `(key, version, reason)`당 WARN 1회 `[Daram 정책] {key} 값을 쓸 수 없어 코드 기본값 사용 (사유: {reason})`. `droppedElements`가 있으면 `(key, version)`당 WARN 1회(버린 개수만). `MISSING`은 여기서 로그하지 않는다(Task 5 담당). 카탈로그에 없는 policy로 `get()`해도 동작하며 미선언 읽기로 기록하지 않는다(선언 자체가 객체이므로).
  - `public Set<String> declaredKeys()`.
  - `public PolicyReport report()` — `record PolicyReport(Long snapshotVersion, List<String> declaredKeys, List<String> missingInSnapshot, List<String> usingFallback, List<String> undeclaredReads)`; 각 목록 정렬. `missingInSnapshot` = 선언 키 중 스냅샷에 정책 항목 자체가 없는 키. `usingFallback` = 선언 키를 현재 스냅샷으로 resolve했을 때 `usedFallback`인 키. `undeclaredReads` = 아래 deprecated 경로로 읽힌 미선언 키.
  - 기존 `getString/getInt/getDouble/getBoolean/getJson`에 `@Deprecated` 추가, 반환 로직 불변. 읽은 key가 `declaredKeys()`에 없으면 key당 WARN 1회 `[Daram 정책] 미선언 정책 읽기: {key} — DaramPolicy로 선언하세요` 그리고 `undeclaredReads`에 추가. 선언된 key면 경고 없음.
- Autoconfig: `systemPolicyClient(LocalSnapshotStore, ObjectMapper, ObjectProvider<DaramPolicyCatalog> catalogs)` → `catalogs.orderedStream().toList()`.

- [ ] **Step 1: 실패 테스트 작성** — 실제 `LocalSnapshotStore`(임시 디렉터리)에 `ConfigurationSnapshot`(version·`systemPolicies`)을 `update()`로 넣어 사용:
  - `getReturnsCurrentValueThenSnapshotDefaultThenCodeFallback` — currentValue "5"→5; currentValue null·defaultValue "6"→6; 정책 없음→코드 기본값.
  - `resolutionIsCachedPerSnapshotVersion` — 같은 버전에서 `get` 2회 시 `ObjectMapper` spy의 `readValue`(JSON 정책) 호출 1회; 새 버전 `update` 후 다시 호출됨.
  - `invalidValueWarnsOncePerSnapshotVersion` (OutputCapture) — "abc" 값으로 `get` 3회 → WARN 1회, 값 "abc"는 로그에 없음; 새 버전(여전히 "abc") → WARN 1회 더.
  - `catalogConflictAcrossCatalogsFailsFast` — `ofInt("K",1)`과 `ofInt("K",2)`를 서로 다른 카탈로그로 → 생성자 `IllegalStateException` 메시지에 "K".
  - `duplicateIdenticalDeclarationIsAllowed` — 같은 선언 2개 → 예외 없음, `declaredKeys()` = {"K"}.
  - `deprecatedReadOfUndeclaredKeyWarnsOnceAndIsReported` — `getInt("X", 1)` 2회 → WARN 1회, `report().undeclaredReads()` = ["X"], 반환값은 기존과 동일.
  - `deprecatedReadOfDeclaredKeyDoesNotWarn`.
  - `reportListsMissingAndFallback` — 선언 A(스냅샷에 있음·유효), B(스냅샷에 없음), C(스냅샷에 있으나 "abc") → missing=[B], usingFallback=[B, C].
- [ ] **Step 2: 실패 확인** — `./mvnw -q -pl daram-sdk-spring-boot-starter test -Dtest=SystemPolicyClientTest` Expected: 컴파일 실패.
- [ ] **Step 3: 구현** — 위 Interfaces대로. 캐시는 `ConcurrentHashMap<String, CachedResolution>`(version, resolution).
- [ ] **Step 4: 통과 + 스타터 전체 테스트** — `./mvnw -q -pl daram-sdk-spring-boot-starter -am install` Expected: BUILD SUCCESS(기존 35개 포함 통과).
- [ ] **Step 5: Commit** — `git commit -m "feat(sdk): policy catalog and typed SystemPolicyClient.get with per-version cache"`

---

### Task 4: `ConfigBoundaryVerifier` (경계 검사)

**Files:**
- Create: `daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/config/boundary/ConfigBoundaryMode.java`
- Create: `.../config/boundary/BoundaryViolation.java`, `.../config/boundary/BoundaryResult.java`, `.../config/boundary/ConfigBoundaryVerifier.java`
- Modify: `daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/config/DaramSdkProperties.java` (중첩 `ConfigBoundary configBoundary`: `ConfigBoundaryMode mode = WARN`, `Boolean deployed = null`)
- Modify: `DaramAutoConfiguration.java` (검증 빈 등록·기동 시 1회 실행)
- Test: `daram-sdk-spring-boot-starter/src/test/java/com/daram/admin/sdk/config/boundary/ConfigBoundaryVerifierTest.java`

**Interfaces:**
- Produces:
  - `public enum ConfigBoundaryMode { OFF, WARN, STRICT }`
  - `public record BoundaryViolation(String property, Source source, String origin)` + `public enum Source { LITERAL_IN_PACKAGED_CONFIG, PLACEHOLDER_DEFAULT, NOT_SET }`; `origin`은 Origin 문자열(없으면 null). 값은 담지 않는다.
  - `public record BoundaryResult(ConfigBoundaryMode mode, boolean deployed, List<BoundaryViolation> violations)`
  - `public ConfigBoundaryVerifier(ConfigurableEnvironment env, DaramSdkProperties props, Map<String, String> systemEnv)`; `public BoundaryResult verify()`; `public BoundaryResult getLastResult()`(아직 `enforce()` 전이면 `verify()` 결과); `public BoundaryResult enforce()` — `verify()` 후 위반마다 WARN 1회 `[Daram 설정 경계] {property} 가 배포 환경 변수/외부 설정이 아닌 {source}({origin})에서 왔습니다`; STRICT이고 위반이 있으면 `IllegalStateException("Daram config boundary violations (STRICT): " + 프로퍼티·source 목록)`.
  - 자동 구성: `@Bean ConfigBoundaryVerifier daramConfigBoundaryVerifier(ConfigurableEnvironment, DaramSdkProperties)`(`System.getenv()` 전달) + 같은 빈 초기화 시 `enforce()` 1회 호출(예: `InitializingBean`). 결과는 Task 5가 쓰도록 `getLastResult()`로 노출.
- 판정 알고리즘(스펙 §5.1, §8.1):
  1. `deployed` = `props.configBoundary.deployed` ?: `systemEnv.containsKey("KUBERNETES_SERVICE_HOST")`. `mode == OFF` 또는 `!deployed` → 위반 없음.
  2. 대상 3개 각각: `ConfigurationPropertySources.get(env)`를 우선순위 순으로 돌며 `getConfigurationProperty(ConfigurationPropertyName.of(name))`가 처음 null이 아닌 소스를 찾는다(relaxed binding: `DARAM_SDK_ENV_TYPE`도 여기서 잡힌다).
  3. 못 찾음 → `client-key`는 위반 아님(기존 미설정 WARN이 담당), 나머지는 `NOT_SET`.
  4. 찾은 소스의 underlying `PropertySource`가 `SystemEnvironmentPropertySource`이거나 이름이 `systemProperties`/`commandLineArgs` → 통과.
  5. 그 외: 원시 값이 `^\$\{([^:}]+)(:.*)?\}$` 형태면 그 이름이 `systemEnv` 또는 `System.getProperties()`에 있으면 통과, 없으면 `PLACEHOLDER_DEFAULT`. 리터럴이면 Origin(또는 PropertySource 이름)이 classpath 리소스(`class path resource` 또는 `classpath:` 포함)일 때 `LITERAL_IN_PACKAGED_CONFIG`, 아니면(외부 파일·ConfigMap 마운트) 통과.

- [ ] **Step 1: 실패 테스트 작성** — `StandardEnvironment`에 `OriginTrackedMapPropertySource`(이름 `"Config resource 'class path resource [application.yml]' via location 'optional:classpath:/'"`, Origin = `TextResourceOrigin` with `ClassPathResource`)와 `SystemEnvironmentPropertySource`를 조합해 구성:
  - `localRunIsNotChecked` — systemEnv에 `KUBERNETES_SERVICE_HOST` 없음, yml 리터럴만 → violations 비어 있음, `deployed=false`.
  - `literalInPackagedYmlIsViolationWhenDeployed` — `daram.sdk.env-type: DEV` 리터럴, deployed → `[env-type, LITERAL_IN_PACKAGED_CONFIG]`.
  - `envVarViaRelaxedBindingIsNotAViolation` — `SystemEnvironmentPropertySource`에 `DARAM_SDK_ENV_TYPE=DEV`, `DARAM_SDK_MANAGEMENT_URL=http://x:8080`, `DARAM_SDK_CLIENT_KEY=k` + yml 리터럴도 존재 → violations 비어 있음.
  - `placeholderResolvedFromEnvPasses` / `placeholderDefaultIsViolation` — yml `management-url: ${DARAM_MANAGEMENT_URL:http://localhost:8080}`; systemEnv에 `DARAM_MANAGEMENT_URL` 있으면 통과, 없으면 `PLACEHOLDER_DEFAULT`.
  - `missingEnvTypeIsNotSetButMissingClientKeyIsIgnored` — 아무 소스에도 없음 → env-type·management-url `NOT_SET`, client-key 위반 없음.
  - `externalFileSourceIsAllowed` — Origin이 `file:/config/application.yml`인 리터럴 → 통과.
  - `offModeSkips`, `deployedOverrideFalseSkips`.
  - `strictModeThrowsWithPropertyNamesOnly` — STRICT·위반 1건 → `enforce()`가 `IllegalStateException`, 메시지에 `daram.sdk.env-type` 포함, 값 `DEV`는 미포함.
  - `warnModeLogsWithoutValues` (OutputCapture) — client-key가 yml 리터럴 `dk_secret…`일 때 WARN에 `daram.sdk.client-key`는 있고 `dk_secret`은 없음.
- [ ] **Step 2: 실패 확인** — `./mvnw -q -pl daram-sdk-spring-boot-starter test -Dtest=ConfigBoundaryVerifierTest` Expected: 컴파일 실패.
- [ ] **Step 3: 구현** — 위 알고리즘. 자동 구성 빈과 `DaramSdkProperties.ConfigBoundary` 추가.
- [ ] **Step 4: 통과 + 스타터 전체** — `./mvnw -q -pl daram-sdk-spring-boot-starter -am install` Expected: BUILD SUCCESS.
- [ ] **Step 5: Commit** — `git commit -m "feat(sdk): config boundary verifier with WARN/STRICT modes"`

---

### Task 5: 스냅샷 대조 + 기동 요약 로그 (`PolicyReconciler`)

**Files:**
- Modify: `daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/cache/LocalSnapshotStore.java` (리스너)
- Create: `daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/policy/PolicyReconciler.java`
- Modify: `DaramAutoConfiguration.java`
- Test: `daram-sdk-spring-boot-starter/src/test/java/com/daram/admin/sdk/policy/PolicyReconcilerTest.java`

**Interfaces:**
- Consumes: Task 3 `SystemPolicyClient.report()`, Task 4 `ConfigBoundaryVerifier.getLastResult()`.
- Produces:
  - `LocalSnapshotStore.addUpdateListener(Consumer<ConfigurationSnapshot> listener)` — `update()`가 스냅샷을 저장한 **뒤** 등록 순서대로 호출. 리스너 예외는 잡아서 WARN 후 다음 리스너 계속.
  - `public class PolicyReconciler`(생성자 `(SystemPolicyClient, ConfigBoundaryVerifier, LocalSnapshotStore)`): `void logStartupSummary()` — `ApplicationReadyEvent`에서 1회. INFO 한 줄: `[Daram 설정] boundary={mode} deployed={bool} violations={n} snapshotVersion={v|none} declared={n} fallback={keys} missing={keys}`. missing이 비어 있지 않으면 WARN `[Daram 정책] 스냅샷에 없는 선언 정책: {keys}`.
  - `void onSnapshotUpdated(ConfigurationSnapshot s)` — 직전 missing 집합과 비교해 새로 빠진 키는 WARN `[Daram 정책] 스냅샷에서 사라진 선언 정책: {keys}`, 다시 생긴 키는 INFO `[Daram 정책] 선언 정책 복구: {keys}`. 변화 없으면 로그 없음.
  - 로그에 정책 값은 절대 포함하지 않는다.

- [ ] **Step 1: 실패 테스트 작성** (OutputCapture)
  - `noSnapshotUsesFallbackForAllDeclared` — 스냅샷 없음, 선언 A·B → 요약에 `snapshotVersion=none`, `fallback=[A, B]`, `missing=[A, B]`, 예외 없음.
  - `startupSummaryIncludesBoundaryResult` — verifier 결과 WARN·deployed·위반 1 → `boundary=WARN deployed=true violations=1`.
  - `updateLogsNewlyMissingAndRecovered` — v1(A,B 있음) → v2(B 없음): WARN에 B; v3(B 복귀): INFO 복구에 B; v4(동일): 추가 로그 없음.
  - `listenerFailureDoesNotBreakSnapshotUpdate` — 예외 던지는 리스너 + 정상 리스너 → `store.get()`은 새 스냅샷, 정상 리스너 호출됨.
  - `summaryNeverContainsPolicyValues` — 정책 값 "secret-ish-value"가 로그에 없음.
- [ ] **Step 2: 실패 확인** — `./mvnw -q -pl daram-sdk-spring-boot-starter test -Dtest=PolicyReconcilerTest` Expected: 컴파일 실패.
- [ ] **Step 3: 구현** — 자동 구성에서 `PolicyReconciler` 빈 생성 시 `store.addUpdateListener(reconciler::onSnapshotUpdated)` 등록, `@EventListener(ApplicationReadyEvent.class)`로 요약.
- [ ] **Step 4: 통과 + 스타터 전체** — `./mvnw -q -pl daram-sdk-spring-boot-starter -am install` Expected: BUILD SUCCESS.
- [ ] **Step 5: Commit** — `git commit -m "feat(sdk): reconcile declared policies against snapshot and log startup summary"`

---

### Task 6: sample-receiver 이전 + daram-admin 문서 마무리

**Files:**
- Create: `sample-receiver-service/src/main/java/com/example/receiver/config/ReceiverPolicies.java`
- Modify: `sample-receiver-service/src/main/java/com/example/receiver/controller/ExternalWebhookController.java` (55, 57, 131행 정책 읽기)
- Modify: `PORTFOLIO.md`, `docs/02-features-and-architecture.md`(SDK 기능 절이 있으면), `docs/03-getting-started-and-usage.md`(SDK 연동 절에 05 링크)

**Interfaces:**
- Consumes: Task 2·3 API.
- Produces: `ReceiverPolicies.RATE_LIMIT_TPS = DaramPolicy.ofInt("rate_limit_tps", 100)`, `MAINTENANCE_MODE = DaramPolicy.ofBoolean("maintenance_mode", false)`, `@Bean DaramPolicyCatalog receiverPolicyCatalog()`(같은 클래스를 `@Configuration`으로).

- [ ] **Step 1: 이전** — 컨트롤러가 `systemPolicyClient.get(ReceiverPolicies.X)`를 쓰도록 변경.
- [ ] **Step 2: 빌드** — `./mvnw -q -f sample-receiver-service/pom.xml package` (또는 기존 빌드 방식) Expected: BUILD SUCCESS, deprecated 경고 없음.
- [ ] **Step 3: PORTFOLIO 갱신** — 기능 목록 행("설정 경계 정의 & SDK 강제": `ConfigBoundaryVerifier`, `DaramPolicy`/`DaramPolicyCatalog`, Spring `Origin`/`ConfigurationPropertySources`, 존재 이유), §3에 심층 분석 소절(4요소: Problem/How/Tech/Resilience — 로그 전용 노출 결정, WARN→STRICT, fallback 비실패 원칙 포함), §4 ADR 행(로그 전용 노출, 선언형 정책, relaxed binding 표준 env 이름), §5 QA 수치를 `./mvnw -q install` 결과로 갱신.
- [ ] **Step 4: 전체 빌드** — `./mvnw -q install && npm --prefix daram-admin-ui run build` Expected: BUILD SUCCESS.
- [ ] **Step 5: Commit** — `git commit -m "refactor(sample): declare receiver policies; docs: config boundary in portfolio"`

---

### Task 7: ysg-batch 이전 (저장소 `/Users/jes/workspace/ysg-batch`)

**Files:**
- Create: `src/main/java/com/ysg/batch/config/YsgBatchPolicies.java`
- Modify: `config/YsgBatchProperties.java`(정책 키·기본값 필드 제거), `client/DaramAptTradeClient.java`, `service/AptTradeSyncService.java`, `job/AptTradeDailySyncJob.java`, `job/AptComplexGeocodeJob.java`, `geocode/GeocodeMode.java`, `household/ComplexHouseholdJob.java`
- Delete: `config/BoundedPolicy.java`, `test/.../config/BoundedPolicyTest.java`(범위 검증은 SDK `range`로 이동; 범위 경계 케이스는 `YsgBatchPoliciesTest`로 옮김)
- Modify: `src/main/resources/application.yml`(`ysg.batch.mode-policy-key`·`num-of-rows-policy-key`·`default-api-mode`·`default-num-of-rows` 삭제; `daram.sdk.management-url`을 리터럴 `http://localhost:8080`로), `application-k8s.yml`(`daram:` 블록 전체 삭제 — application.yml과 중복이고 환경별 값은 env로 옮김)
- Test: `src/test/java/com/ysg/batch/config/YsgBatchPoliciesTest.java` + 기존 정책 사용 테스트 수정(`MaxRangePolicyTest`, `GeocodeModeGuardTest`, `AptComplexGeocodeJobTest`, `ComplexHouseholdJobTest`, `DaramAptTradeClientTest`, `GeocodingClientTest`)

**Interfaces:**
- Consumes: Task 2·3 API (새 SDK를 로컬 설치: `cd /Users/jes/workspace/daram-admin && ./mvnw -q install -DskipTests`).
- Produces: `YsgBatchPolicies`(`@Configuration`, `@Bean DaramPolicyCatalog ysgBatchPolicyCatalog()`) 상수 — 기존 값 그대로:

| 상수 | 선언 |
|---|---|
| `APT_API_MODE` | `ofString("APT_API_MODE", "mock")` |
| `APT_API_NUM_OF_ROWS` | `ofInt("APT_API_NUM_OF_ROWS", 1000)` (호출부 `Math.max(1, …)` 유지) |
| `APT_SYNC_LOOKBACK_MONTHS` | `ofInt("APT_SYNC_LOOKBACK_MONTHS", 2)` (호출부 `Math.max(1, …)` 유지) |
| `APT_RESYNC_LOOKBACK_MONTHS` | `ofInt("APT_RESYNC_LOOKBACK_MONTHS", 12)` (호출부 유지) |
| `APT_SYNC_MAX_RANGE_MONTHS` | `ofInt("APT_SYNC_MAX_RANGE_MONTHS", 60).range(1, 240)` |
| `GEOCODE_API_MODE` | `ofString("GEOCODE_API_MODE", "mock")` |
| `GEOCODE_MOCK_LIMIT` | `ofInt("GEOCODE_MOCK_LIMIT", 2000).range(1, 100_000)` |
| `GEOCODE_LOCAL_LIMIT` | `ofInt("GEOCODE_LOCAL_LIMIT", 20000).range(1, 100_000)` |
| `KAPT_LIST_REFRESH_DAYS` | `ofInt("KAPT_LIST_REFRESH_DAYS", 30).range(1, 365)` |
| `KAPT_BASIS_DAILY_LIMIT` | `ofInt("KAPT_BASIS_DAILY_LIMIT", 4500).range(0, 5000)` |
| `BLD_DAILY_LIMIT` | `ofInt("BLD_DAILY_LIMIT", 2000).range(0, 5000)` |
| `HOUSEHOLD_MAX_CONSECUTIVE_FAILURES` | `ofInt("HOUSEHOLD_MAX_CONSECUTIVE_FAILURES", 20).range(1, 1000)` |

`AptTradeDailySyncJob.resolveTargetMonths`의 `(String lookbackPolicyKey, int defaultLookbackMonths)` 파라미터는 `DaramPolicy<Integer> lookbackPolicy`로 바꾼다. `GeocodeMode.resolve(SystemPolicyClient)`는 프로퍼티 인자 없이 `get(GEOCODE_API_MODE)`.

- [ ] **Step 1: 실패 테스트 작성** — `YsgBatchPoliciesTest`: 카탈로그에 위 12개 키가 정확히 있음(`declaredKeys()` 비교), 각 범위 경계(예: `KAPT_BASIS_DAILY_LIMIT` "0"→0, "5001"→4500, `APT_SYNC_MAX_RANGE_MONTHS` "240"→240, "241"→60), `APT_API_MODE` 공백→"mock". 기존 테스트의 mock 스텁은 `when(policy.get(any())).thenAnswer(inv -> ((DaramPolicy<?>) inv.getArgument(0)).fallback())` 후 필요한 키만 `when(policy.get(YsgBatchPolicies.X)).thenReturn(…)`로 교체.
- [ ] **Step 2: 실패 확인** — `./mvnw -q test` Expected: 컴파일 실패(`YsgBatchPolicies` 없음).
- [ ] **Step 3: 이전 구현** — 위 표대로 선언, 호출부 교체, `BoundedPolicy`·프로퍼티 필드·yml 항목 삭제.
- [ ] **Step 4: 전체 테스트** — `./mvnw -q test` Expected: BUILD SUCCESS, `grep -rn "getInt(\|getString(\|BoundedPolicy" src/main/java | grep -v "rs\.get"` 결과 없음.
- [ ] **Step 5: 설정 확인** — `grep -n "daram:" src/main/resources/application-k8s.yml` 결과 없음, `grep -n "policy-key\|default-api-mode\|default-num-of-rows" src/main/resources/application.yml` 결과 없음.
- [ ] **Step 6: Commit (로컬만)** — `git commit -m "refactor: declare daram policies in YsgBatchPolicies; move env-specific sdk config to k8s env"`

---

### Task 8: ysg-api 이전 (저장소 `/Users/jes/workspace/ysg-api`)

**Files:**
- Modify: `src/main/java/com/ysg/api/config/ApiPolicies.java`, `config/CorsConfig.java`(필요 시), `price/StationPriceController.java`(호출만 유지)
- Modify: `src/main/resources/application.yml`(`management-url`을 리터럴 `http://localhost:8080`로, `client-key` 줄 삭제 — relaxed binding으로 `DARAM_SDK_CLIENT_KEY`가 들어옴), `application-k8s.yml`(`daram:` 블록 삭제)
- Test: `src/test/java/com/ysg/api/config/ApiPoliciesTest.java`, `CorsConfigTest.java`, `StationPriceListTest.java` 수정

**Interfaces:**
- Consumes: Task 2·3 API.
- Produces: `ApiPolicies`에 상수 `CORS_ALLOWED_ORIGINS = DaramPolicy.ofStringList("YSG_API_CORS_ALLOWED_ORIGINS", List.of("http://localhost:5173", "https://yeoksegwon-nation.vercel.app", "https://ysg.daram.space")).elementPattern("^https?://[^/\\s]+$")`, `PRICE_CACHE_MAX_AGE_SECONDS = DaramPolicy.ofInt("YSG_API_PRICE_CACHE_MAX_AGE_SECONDS", 3600).range(0, 86_400)`, `@Bean DaramPolicyCatalog ysgApiPolicyCatalog()`. 공개 메서드 `corsAllowedOrigins()`·`priceCacheControl()` 시그니처 유지. 자체 `warnOnce`·`ORIGIN` 패턴·`DEFAULT_*` 상수 삭제(SDK가 담당).

- [ ] **Step 1: 테스트 수정** — `ApiPoliciesTest`: 기존 케이스(정책 없음→기본 목록, 일부 형식 오류→나머지만, 전부 오류→기본 목록, 캐시 -1/86401→3600, 0·86400 허용)를 실제 `SystemPolicyClient`+`LocalSnapshotStore`(임시 디렉터리) 기반으로 유지. 
- [ ] **Step 2: 실패 확인** — `./mvnw -q test` Expected: 컴파일 실패 또는 해당 테스트 실패.
- [ ] **Step 3: 이전 구현**.
- [ ] **Step 4: 전체 테스트** — `./mvnw -q test` Expected: BUILD SUCCESS, `grep -rn "getInt(\|getString(" src/main/java` 결과 없음.
- [ ] **Step 5: Commit (로컬만)** — `git commit -m "refactor: declare daram policies; move env-specific sdk config to k8s env"`

---

### Task 9: gitops overlay env (저장소 `/Users/jes/workspace/daram-gitops`)

**Files:**
- Create: `apps/ysg-batch/overlays/lab/sdk-env.yaml`, `apps/ysg-api/overlays/lab/sdk-env.yaml`
- Modify: 두 overlay의 `kustomization.yaml`에 `patches: - path: sdk-env.yaml` 추가(`images:` 블록은 CI의 yq가 갱신하므로 건드리지 않음)

**Interfaces:** Produces: 컨테이너 env `DARAM_SDK_ENV_TYPE=DEV`, `DARAM_SDK_MANAGEMENT_URL=http://daram-management-api:8080`, `DARAM_SDK_CONFIG_BOUNDARY_MODE=WARN`.

- [ ] **Step 1: 패치 작성** — strategic merge patch: `apiVersion: apps/v1`, `kind: Deployment`, `metadata.name: ysg-batch`(또는 `ysg-api`), `spec.template.spec.containers: - name: ysg-batch`(또는 `ysg-api`) `env:` 위 3개. base의 기존 env(`DARAM_SDK_CLIENT_KEY` 등)는 이름 기준 병합으로 유지.
- [ ] **Step 2: 렌더 확인** — `kubectl kustomize apps/ysg-batch/overlays/lab | grep -A1 -E "DARAM_SDK_(ENV_TYPE|MANAGEMENT_URL|CONFIG_BOUNDARY_MODE|CLIENT_KEY)"` Expected: 4개 모두 출력. ysg-api도 동일.
- [ ] **Step 3: Commit (로컬만)** — `git commit -m "feat(ysg): inject env-specific daram sdk config via lab overlay"`

---

### Task 10: 롤아웃 (컨트롤러 수행, 단계마다 사용자 승인)

서브에이전트에 위임하지 않는다. 각 푸시 전 사용자에게 확인한다.

- [ ] **Step 1:** daram-admin `main` 푸시(SDK·문서). CI 성공·관리 API/UI 재배포 확인(관리 API 동작 불변).
- [ ] **Step 2:** daram-gitops 푸시(Task 9, WARN). ArgoCD 반영 후 기존 ysg 이미지가 정상 기동하는지 확인(구 SDK는 새 env를 relaxed binding으로 받아도 같은 값).
- [ ] **Step 3:** ysg-batch, ysg-api 푸시(CI가 새 SDK로 빌드·gitops 태그 갱신). 각 pod 로그 확인: `kubectl -n lab logs deploy/ysg-batch | grep "Daram 설정"` → `boundary=WARN deployed=true violations=0 … fallback=[] missing=[]`, `미선언 정책 읽기` 0건. ysg-api도 동일. 배치 하트비트·ysg-api 응답 정상.
- [ ] **Step 4:** 위반 0이면 gitops overlay의 `DARAM_SDK_CONFIG_BOUNDARY_MODE`를 `STRICT`로 바꿔 푸시. pod 정상 기동·요약 로그 `boundary=STRICT` 확인.
- [ ] **Step 5:** PORTFOLIO §5 검증 결과에 lab 롤아웃 결과 추가 후 커밋·푸시.
