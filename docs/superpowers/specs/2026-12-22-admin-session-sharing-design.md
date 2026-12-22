# 관리 서버 세션 공유 설계 (2026-12-22)

## 의도와 이유

관리 서버(`daram-management-api`)는 로그인 세션을 각 pod 메모리에만 저장한다. 2026-12-13에 HPA가 pod를 3대로 늘리자, 로그인하지 않은 pod로 간 요청이 401을 받아 화면이 로그아웃되었다(원인 문서: `docs/2026-12-13-관리서버-다중-인스턴스-로그아웃.md`). 임시로 HPA `maxReplicas`를 1로 고정했다(daram-gitops 373ddb2).

이 작업은 세션을 공유 저장소로 옮겨 서버가 몇 대든 로그인이 유지되게 하고, HPA 최대치를 3으로 되돌린다. 포트폴리오 관점에서는 "무상태 수평 확장 + 분산 환경에서도 깨지지 않는 보안 제어(중복 로그인 차단, 강제 퇴출, 시도 횟수 제한)"를 보여주는 것이 목적이다.

## 목표

1. 요청이 어느 pod로 가도 같은 세션으로 처리된다.
2. 중복 로그인 차단과 관리자 강제 퇴출(계정 잠금·임시 비밀번호 발급·OTP 초기화·사용자 삭제 등)이 다른 pod의 세션에도 즉시 적용된다.
3. 세션 단위 시도 제한(프로젝트 영구 삭제 재인증 OTP 5회, OTP 재발급 확인 5회)이 여러 pod에 동시에 요청이 와도 정확히 지켜진다.
4. 세션 만료 15분, 쿠키 이름 `DARAM_SESSION_ID`, HttpOnly, SameSite=Lax 등 기존 동작은 그대로 유지한다.
5. lab 검증 후 HPA `maxReplicas`를 1에서 3으로 되돌리고 임시 주석을 지운다.

## 비목표

- 권한 변경이 이미 로그인한 세션에 반영되는 시점은 지금과 같다(세션 사용자 정보 갱신 시점). 세션 공유로 바뀌지 않으며 이번 범위가 아니다.
- 로그인 방식 변경(Spring Security 인증 체계로 전환, JWT 등)은 하지 않는다.
- Redis 도입은 하지 않는다(lab의 Redis는 argocd 전용).
- sticky session은 쓰지 않는다(pod가 줄면 로그인이 끊기는 문제가 남는다).
- 관리 화면(UI) 변경은 없다.

## 반(反)목표 — 기술적으로 동작해도 실패로 보는 것

- 서버가 여러 대일 때 재인증 OTP 시도가 5회를 넘을 수 있는 경우.
- 강제 퇴출했는데 다른 pod의 세션이 살아 있는 경우.
- 클래스 변경 후 배포했을 때 이전 세션을 읽지 못해 500 에러가 나는 경우(401로 처리되어 다시 로그인해야 한다).
- MCP 키·SDK 클라이언트 요청처럼 세션이 필요 없는 요청이 세션 행을 만드는 경우.

## 제약

- Java 17, Spring Boot 3.5.16. 테스트는 H2(PostgreSQL 모드), lab은 PostgreSQL 17.12.
- 스키마는 Flyway로만 관리한다. 새 버전은 `V13`이다(V1~V12는 바꾸지 않는다).
- lab PostgreSQL `max_connections` = 100, 현재 사용 26(2026-12-22 확인). HikariCP 기본 풀 10 × 최대 3대 = 30이라 여유가 있다.
- 노드 3대, 각 약 2.6Gi. 관리 서버 pod는 요청 256Mi, 최대 512Mi.

## 방식 검토

**세션 저장소**
- **Spring Session JDBC + 기존 PostgreSQL (선택)**: 추가 인프라가 없고, 사용자 이름 색인(`FindByIndexNameSessionRepository`)으로 사용자별 세션 조회·삭제가 된다.
- Spring Session Redis: 성능은 좋지만 Redis를 새로 띄우고 운영해야 한다. 제외.
- Traefik sticky session: 코드 변경이 없지만 pod가 줄거나 재시작하면 로그인이 끊기고, 중복 로그인 차단도 pod별로 남는다. 제외.

**세션 단위 시도 횟수(재인증 OTP)** — 사용자가 결정
- A. 세션에 두고 바꿀 때마다 다시 저장: 변경이 작지만, 두 pod에 동시에 요청이 오면 같은 값을 읽어 5회를 넘길 수 있다.
- **B. DB 테이블에서 원자적으로 갱신 (사용자 선택)**: pod 수와 관계없이 정확히 5회가 지켜진다.

**최대 대수** — 사용자가 결정: **3대**. 구조상 상한은 없고, 실제 한계는 `min(DB 연결 여유 ÷ pod당 풀 크기, 노드 메모리)`다. lab에서는 노드 메모리 기준 3대가 적정선이다.

## 설계

### 1. Spring Session JDBC

- 의존성 `org.springframework.session:spring-session-jdbc`(Boot 관리 버전)를 `daram-management-api`에 추가한다.
- `spring.session.jdbc.initialize-schema: never` — 테이블은 Flyway V13이 만든다.
- 테이블은 Spring Session 표준 스키마(`SPRING_SESSION`, `SPRING_SESSION_ATTRIBUTES`, PostgreSQL용)를 V13에 그대로 옮긴다. H2(PostgreSQL 모드) 테스트에서도 같은 스크립트가 돌아야 한다.
- 만료 시간과 쿠키는 기존 `server.servlet.session.*` 설정을 그대로 쓴다. Spring Session 적용 뒤에도 쿠키 이름·속성이 같은지 테스트로 확인한다.
- 만료 세션 정리는 Spring Session 기본 cleanup 작업(매분)을 쓴다. 모든 pod에서 돌아도 만료 행 삭제라 안전하다.
- **저장 시점은 `flush-mode: immediate`** (설계자 판단). 기본값(요청 끝에 저장)이면 같은 사용자가 두 pod에서 동시에 로그인할 때 서로의 세션을 아직 DB에서 못 봐 둘 다 살아남는다. 즉시 저장하면 `setAttribute`마다 DB 쓰기가 늘지만, 관리 화면 트래픽에서는 문제가 되지 않는다.
- 로그인 전 단계(비밀번호 확인 후 OTP 대기)의 세션도 DB에 행이 생긴다. 로그인에 필요한 정상 세션이고 15분 뒤 정리되므로 허용한다.

### 2. 세션에 저장하는 값

- `AuthDto.LoginSuccessResponse`, `AuthDto.MenuPermissionDto` 및 그 안의 모든 타입을 `Serializable`로 만들고 `serialVersionUID`를 명시한다.
- 그 밖의 세션 값(`PRE_AUTH_USERNAME`, `PENDING_OTP_SECRET`, `PENDING_OTP_CREATED_AT`)은 String·Instant라 그대로 둔다.
- 세션 값을 꺼내 직접 바꾸는 곳이 없어야 한다. 바꾸면 반드시 `setAttribute`로 다시 저장한다.
- **역직렬화 실패**(클래스 변경 후 배포 등)는 500이 나면 안 된다. 읽지 못한 속성은 없는 것으로 처리한다: 세션 사용자 정보를 읽지 못하면 세션이 없는 것과 같아 401, 그 밖의 속성(대기 중 OTP 등)은 값이 없을 때의 기존 흐름(처음부터 다시)을 탄다. (구현 단계 판단: 세션 전체 파기 대신 속성 단위로 처리. 세션에 넣는 사용자 정의 클래스는 사용자 정보 하나뿐이라 결과가 같고, 나머지는 안전한 쪽으로 실패한다.)

### 3. 사용자 이름 색인과 중복 로그인·강제 퇴출

- 로그인 완료 시점(2FA 성공, 그리고 비밀번호 변경 후 세션 재발급 — 현재 `AuthService`에서 `sessionControlManager.registerSession`을 부르는 두 곳)에 `FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME` 속성에 사용자 이름을 넣는다.
- `SessionControlManager`는 pod 메모리 맵을 버리고 `FindByIndexNameSessionRepository`를 쓴다.
  - `registerSession(username, session)`: 해당 사용자의 세션 중 지금 세션이 아닌 것을 모두 삭제한다. 기존과 같은 `[중복 로그인 차단]` 경고 로그를 남긴다.
  - `forceExpireUser(username)`: 해당 사용자의 세션을 모두 삭제한다. 기존 `[관리자 강제 퇴출]` 로그를 남긴다.
  - `removeSession(username)`: 로그아웃은 `session.invalidate()`가 저장소에서 지우므로 별도 처리가 필요 없다. **사용자 삭제 시에는 `forceExpireUser`로 바꿔 그 사용자의 세션을 모두 지운다**(설계자 판단: 지금은 다음 요청에서야 끊기지만, 즉시 끊는 편이 안전하다).
- 공개 메서드 이름과 호출부는 유지해, `AuthService` 변경을 최소화한다.
- **동시 로그인 직렬화** (설계자 판단): 로그인 완료 처리(세션 등록 직전)에서 사용자 행을 `findByIdForUpdate`로 잠근다. 즉시 저장(1절)과 합쳐, 같은 사용자의 동시 로그인은 순서대로 처리되고 마지막 로그인 하나만 남는다. 지금 pod 한 대에서 메모리 맵이 보장하던 것과 같은 결과다.

### 4. 세션 단위 시도 횟수 테이블 (B안)

- V13에 `session_attempt_counter` 테이블을 만든다.
  - 컬럼: `session_id`(세션 ID), `purpose`(`REAUTH_OTP` | `OTP_REISSUE`), `attempts`(int), `locked`(boolean), `updated_at`.
  - 기본 키 `(session_id, purpose)`.
  - `session_id`는 `SPRING_SESSION.SESSION_ID`를 참조하고 `ON DELETE CASCADE ON UPDATE CASCADE`로 둔다. 세션이 만료·삭제되면 함께 지워지고, `changeSessionId`로 ID가 바뀌어도 따라간다. (설계자 판단. 세션 행이 아직 DB에 없는 시점에 쓰면 FK 오류가 나므로, 쓰기 전에 세션이 저장되어 있는지 구현에서 확인한다. 안 되면 FK 대신 `updated_at` 기준 정리 작업으로 바꾸고 그 판단을 기록한다.)
- 모든 상태 전이는 **조건부 UPDATE 한 문장**으로 원자적으로 처리한다. 영향받은 행 수로 성공 여부를 판단한다.
  - `reserve`: 행이 없으면 만들고(`ON CONFLICT DO NOTHING`), `locked = false AND attempts < 5`일 때만 `attempts + 1`. 1행이면 true.
  - `release`: `attempts > 0`일 때만 `attempts - 1`.
  - `reset`: `attempts = 0`.
  - `lockIfExhausted`: `attempts >= 5 AND locked = false`일 때만 `locked = true`. 1행이면 true → 감사 로그와 세션 파기가 정확히 한 번 일어난다.
- **트랜잭션 경계** (설계자 판단): 시도 횟수 갱신은 요청의 트랜잭션과 별개로 즉시 커밋한다(`REQUIRES_NEW` 또는 자동 커밋). 삭제 작업이 실패해 롤백되어도 예약한 시도가 되돌려지면 안 된다. 지금의 메모리 객체도 롤백과 무관했으므로 같은 의미다.
- `ProjectAdminController.ReauthGuard`(세션 객체 + `synchronized`)는 이 테이블을 쓰는 컴포넌트로 바꾼다. 컨트롤러의 흐름(예약 → 실행 → 성공 시 초기화, OTP 실패 시 한도 확인 후 잠금, OTP 이전 거부 시 반환)과 응답 코드·문구는 그대로 둔다.
- **OTP 재발급 확인 실패 횟수**(`PENDING_OTP_FAILURES`, 지금은 세션 값)도 같은 경쟁 문제가 있으므로 `purpose = OTP_REISSUE`로 이 테이블에 옮긴다(설계자 판단). 재발급 시작 시 0으로 초기화하고, 5번째 실패에서 대기값을 버리는 기존 규칙과 문구는 그대로 둔다.

### 5. 세션을 만들지 않아야 하는 요청

- MCP 키 요청(`McpKeyAuthFilter`), SDK 클라이언트 요청(`SdkClientAuthFilter`), actuator health는 세션을 만들지 않는다. 이 요청 뒤에 `SPRING_SESSION` 행이 생기지 않는지 테스트로 확인한다.

### 6. 배포와 HPA

- 배포 순간 기존 메모리 세션은 사라지므로 사용자는 한 번 다시 로그인한다(1회성, PR과 PORTFOLIO에 명시).
- lab 배포 후 pod 2대 이상에서 번갈아 호출해 로그인 유지, 다른 pod에서의 강제 퇴출, 재인증 5회 제한을 확인한다. 2대 이상을 띄우는 방법(일시적인 `minReplicas` 상향 등 gitops 변경)은 그 단계에서 사용자에게 확인받는다.
- 검증 후 daram-gitops `apps/daram-admin/base/daram-management-api/hpa.yaml`의 `maxReplicas`를 3으로 바꾸고 임시 주석을 지운다. gitops push는 사용자 요청 시에만 한다.

### 7. 테스트

- **두 인스턴스 통합 테스트**: 한 JVM에서 애플리케이션 컨텍스트 두 개를 서로 다른 포트로 띄우고 같은 H2 DB를 공유한다. 쿠키를 들고 두 인스턴스를 번갈아 호출한다.
  - A에서 로그인 → B에서 `/api/v1/auth/session` 200.
  - A에서 로그인한 사용자를 B에서 다시 로그인 → A의 세션은 401.
  - 관리자가 B에서 사용자를 잠금 → A에 있던 그 사용자 세션 401.
  - 로그아웃 후 다른 인스턴스에서 401.
  - 같은 사용자가 두 인스턴스에서 동시에 로그인 → 살아남는 세션은 정확히 하나.
- **시도 횟수 동시성 테스트**: 두 인스턴스에 병렬로 재인증 OTP 실패 요청을 보내도 검증은 정확히 5회, 잠금 감사 로그는 정확히 1건.
- **역직렬화 실패 테스트**: 읽을 수 없는 세션 값이 저장된 쿠키로 요청 → 401(500 아님).
- **세션 미생성 테스트**: MCP 키·SDK 요청 후 세션 행 수 0.
- **마이그레이션**: V13이 H2와 PostgreSQL 17 양쪽에서 적용된다. 기존 V12 검증처럼 lab 임시 PostgreSQL에서 한 번 확인한다.
- 기존 전체 테스트(`./mvnw test`)가 모두 통과해야 한다.

### 8. 문서

- PORTFOLIO.md: 기능 목록, 심층 분석(문제·설계·기술·장애 대응), ADR(Spring Session JDBC 선택 이유, 시도 횟수 DB 원자 갱신), 검증 결과를 갱신한다.
- 원인 문서의 "남은 할 일"을 완료로 갱신한다.

## 구현자에게 남긴 것

- Spring Session 설정 클래스 구성, 시도 횟수 컴포넌트의 이름과 패키지.
- 두 인스턴스 테스트를 띄우는 구체적인 방법(같은 H2 DB를 공유하는 방식).
- 역직렬화 실패를 401로 바꾸는 지점(세션 저장소 래핑, 필터 등).
