# SDK 클라이언트 인증 및 프로젝트 범위 격리 설계

- 작성일: 2026-12-10
- 선행 작업: [프로젝트 RBAC 설계](2026-12-09-project-rbac-design.md) (main `8b8696c`)
- 상태: 사용자 검토 대기

## 1. 존재 이유 (Why)

관리 콘솔 API는 프로젝트 RBAC로 격리됐지만, SDK가 호출하는 경로는 인증이 전혀 없다 (`SecurityConfig`의 `permitAll`, `WebMvcConfig`의 인터셉터 제외).

- `/api/v1/sync/snapshot?projectKey=B&envType=PROD`로 B의 전체 설정과 시크릿 refId를 얻을 수 있다.
- `/api/v1/sync/secret/{refId}`로 그 평문을 얻을 수 있다. `DbEnvelopeSecretProvider.findByRefId`에는 범위 제한이 없다.
- 결과적으로 네트워크에 닿는 누구나 모든 프로젝트·환경의 시크릿을 읽을 수 있다.
- refId는 값이 교체돼도 그대로라서, 권한을 회수당한 사람도 계속 조회할 수 있다.
- 배치 명령 claim, 실행 보고, 락, 하트비트, 텔레메트리도 위조할 수 있다. 예를 들어 다른 프로젝트 배치의 명령을 가로채거나 상태를 조작할 수 있다.

## 2. 목표 / 비목표 / 반목표

**목표**
- SDK의 모든 HTTP 호출에 서비스(클라이언트) 단위 자격 증명을 요구한다.
- 자격 증명이 묶인 (프로젝트, 환경) 밖의 데이터는 읽기와 쓰기를 모두 거부한다.
- 운영 중인 ysg 배치 3종과 sample-receiver-service를 중단 없이 전환한다.

**비목표**
- 인스턴스(파드)별 키.
- mTLS.
- k8s ServiceAccount 연동.
- Kafka 텔레메트리 채널 인증. 브로커 ACL의 영역이며, 후속 과제로 기록한다.
- 시크릿 값 자체의 교체 자동화.

**반목표** (기술적으로는 동작해도 실패로 본다)
- 키를 켜는 순간 운영 배치가 멈추는 것.
- 운영자가 키를 만들어 화면에서는 볼 수 없는 PROD 시크릿 평문을 꺼낼 수 있게 되는 것.
- 키 원문이 DB, 로그, 감사 로그, 응답 어디에든 두 번 이상 노출되는 것.

## 3. 접근 방식 (Approaches)

| 안 | 내용 | 장단점 |
|---|---|---|
| **A. 서비스별 API 키 (채택)** | 프로젝트·환경 아래 클라이언트를 등록하고 키를 발급한다. SDK는 헤더로 키를 보낸다. | 현 구조, 로컬, k8s 어디서나 동작한다. 서비스 하나만 폐기·교체할 수 있고 감사 로그에 출처가 남는다. 대신 키 배포를 운영해야 한다. |
| B. 프로젝트·환경당 키 1개 | 같은 환경의 서버가 키를 공유한다. | 단순하다. 하지만 키 하나가 새면 그 환경 전체가 노출되고, 서버 하나만 끊을 수 없으며, 출처를 추적할 수 없다. |
| C. k8s ServiceAccount 토큰 (TokenReview) | 키를 따로 관리할 필요가 없다. | 로컬과 sample에서 쓸 수 없고 k8s API 권한이 필요하다. |
| D. mTLS | 가장 강력하다. | 인증서 발급·교체 체계가 새로 필요해 현 규모에는 과하다. |

사용자 결정:
- 방식은 A.
- 키 단위는 서비스(클라이언트)별. 같은 서비스의 복제 파드는 키 하나를 공유한다.
- 발급, 교체, 폐기는 SUPER_ADMIN만 한다.

## 4. 결정 사항

### 4.1 데이터 모델 (Flyway V8)

```
sdk_clients
  id               BIGINT IDENTITY PK
  project_key      VARCHAR(64) NOT NULL  FK projects(project_key) ON DELETE CASCADE
  env_type         VARCHAR(32) NOT NULL  -- DEV | QA | PROD
  client_name      VARCHAR(48) NOT NULL  -- 예: ysg-batch-households  ([a-z0-9-], 3~48; 감사 operator `sdk:<name>` 64자 제한)
  status           VARCHAR(16) NOT NULL DEFAULT 'ACTIVE'  -- ACTIVE | REVOKED
  created_by, created_at, revoked_by, revoked_at
  last_used_at     TIMESTAMP NULL
  UNIQUE (project_key, env_type, client_name)

sdk_client_keys
  id               BIGINT IDENTITY PK
  client_id        BIGINT NOT NULL FK sdk_clients(id) ON DELETE CASCADE
  key_prefix       VARCHAR(16) NOT NULL UNIQUE  -- 조회용 공개 접두부
  key_hash         VARCHAR(128) NOT NULL        -- SHA-256(전체 키) hex
  status           VARCHAR(16) NOT NULL         -- ACTIVE | RETIRING | REVOKED
  expires_at       TIMESTAMP NULL               -- RETIRING 키의 유예 만료 시각
  created_by, created_at, last_used_at
```

- **키 형식:** `dk_<prefix 8자>_<secret 32자>`. 영숫자이며 `SecureRandom`으로 만든다.
  - `prefix`로 행을 찾은 뒤 `MessageDigest.isEqual`로 해시를 비교한다(상수 시간).
  - 키가 고엔트로피 난수라서 bcrypt 대신 SHA-256을 쓴다. 요청마다 검증하므로 성능도 고려했다.
- **원문 노출:** 발급과 교체 응답에서 한 번만 내보낸다. 이후 화면에는 `prefix`만 보인다.
- **프로젝트 영구 삭제:** `ProjectAdminService`의 삭제 순서와 건수 미리보기에 `sdk_client_keys`와 `sdk_clients`를 추가한다.

### 4.2 키 교체 (무중단)

- 교체하면 새 키는 ACTIVE가 되고, 기존 ACTIVE 키는 RETIRING이 된다. `expires_at`은 기본 24시간 뒤이며, 1~168시간 사이로 지정할 수 있다.
- 유예 기간에는 두 키를 모두 인정한다. 서비스는 그 사이에 k8s Secret을 갱신하고 재배포한다.
- 유예가 끝난 키는 검증 시점에 거부되고 REVOKED로 바뀐다(지연 처리).
- "즉시 폐기"는 클라이언트의 모든 키를 바로 REVOKED로 만든다. 유출 대응용이다.

### 4.3 서버 검증

- `/api/v1/sync/**`와 `/api/v1/telemetry/**` 앞에 `SdkClientAuthFilter`를 둔다. Spring Security 필터 체인 안이며, 관리 콘솔 세션과는 독립이다.
- 헤더는 `X-Daram-Client-Key`이고, `Authorization: Bearer`도 함께 허용한다.
- 인증에 성공하면 요청 속성에 `SdkPrincipal(projectKey, envType, clientName, clientId)`를 넣는다.
- **범위 강제:** 요청이 지정한 projectKey·envType이 principal과 다르면 403 `SDK_SCOPE_MISMATCH`다.
  - 쿼리: `snapshot`, `version`, `batch/configs`.
  - 바디: `heartbeat`, `batch/register`, `commands/claim`, `executions/report`, 텔레메트리 항목.
  - 텔레메트리는 배치 안 항목 하나라도 범위가 다르면 배치 전체를 403으로 거부한다.
- **secret:** `/sync/secret/{refId}`는 `findByRefIdAndProjectKeyAndEnvType(refId, principal…)`로만 찾는다. 범위 밖이면 존재 여부를 숨기기 위해 404로 응답한다.
- **executions/report:** 기존 executionId 행이 다른 프로젝트·환경 소유면 403이다.
- **locks:** SDK(`DaramBatchCoordinator`)와 서버(`BatchGovernanceService.buildLockKey`)는 이미 `projectKey:envType:jobKey` 형식을 쓴다. 서버는 다시 감싸지 않는다. 대신 lockKey의 `projectKey:envType:` 접두부가 principal과 일치하는지 검증하고, 다르거나 형식이 맞지 않으면 403이다. 구·신 SDK가 섞여도 같은 키라 중복 실행 위험이 없다. *(설계자 판단)*
- **빈 값:** 요청의 projectKey·envType이 null이거나 비어 있으면 principal 값으로 채운다. 값이 있는데 다르면 403이다. null로 범위 검사를 우회할 수 없다. 텔레메트리 항목도 같다. *(설계자 판단)*
- **heartbeat:** 기존 `instanceId` 행이 다른 프로젝트·환경 소유면 403이다. 다른 서비스의 행을 덮어쓰지 못한다. *(설계자 판단)*
- **감사와 출처:**
  - 하트비트(`runtime_instances`)와 실행 이력(`batch_job_executions`)에 `client_name` 컬럼을 추가해 기록한다.
  - `last_used_at`은 1분 단위로만 갱신한다. 요청마다 쓰지 않기 위해서다.
  - 인증 실패와 범위 불일치는 감사 로그에 남긴다. 같은 출처는 1분에 1건으로 제한한다. 감사 로그의 `operator`는 `sdk:<clientName>`(키를 식별하지 못하면 `sdk:anonymous`)로 기록하며, 스키마 변경은 없다. *(설계자 판단)*

### 4.4 전환 모드

설정 `daram.sdk-auth.mode`는 `PERMISSIVE`와 `ENFORCE` 중 하나이고, 기본값은 PERMISSIVE다.

| 요청 | PERMISSIVE | ENFORCE |
|---|---|---|
| 유효한 키, 범위 일치 | 통과 | 통과 |
| 유효한 키, 범위 불일치 | **403** | 403 |
| 잘못된·폐기된·만료된 키 | **401** | 401 |
| 키 없음 | 통과 + 경고 로그 + 집계 | 401 |

- PERMISSIVE에서도 키를 보냈다면 엄격하게 검사한다. 키 없는 요청만 예전처럼 허용한다.
- 키 없는 요청은 DB 테이블 `sdk_keyless_requests(project_key, env_type, instance_id, path_group, last_seen_at, hit_count)`에 upsert로 집계한다. 갱신은 키별 1분 1회로 제한한다. 인그레스 뒤라 IP로는 서비스를 구분할 수 없으므로 요청의 projectKey·envType·instanceId를 쓴다. 재시작이나 다중 인스턴스에서도 유지된다. 관리 화면에는 "최근 24시간 키 없는 요청"으로 보여주며, ENFORCE로 바꿔도 되는지 판단하는 근거다. *(설계자 판단)*
- 모드는 설정값과 재배포로 바꾼다. 런타임 토글은 비목표다.
- `secret` 경로만은 PERMISSIVE에서도 키가 없으면 거부할지 검토했다. 그러면 운영 배치의 시크릿 조회가 끊기므로 다른 경로와 동일하게 처리한다. 노출 기간은 전환 절차로 최소화한다.

### 4.5 SDK (daram-sdk-spring-boot-starter)

- `daram.sdk.client-key` 속성을 추가한다(환경 변수 `DARAM_SDK_CLIENT_KEY`).
- `ConfigurationSyncClient`, `SdkSecretResolver`, `DaramBatchClient`, `HttpTelemetryPublisher`의 `RestClient`에 기본 헤더를 붙인다. 공통 빌더 하나로 모은다.
- 키가 없으면 기동 시 WARN 로그를 한 번 남긴다. 실패는 아니다.
- 401을 받으면 ERROR 로그를 남기고, 기존 재시도·로컬 캐시 동작을 유지한다. 캐시된 스냅샷으로 계속 동작한다.
- 텔레메트리 전송이 401·403이면 그 배치는 재시도하지 않고 버린다(ERROR 로그와 버린 건수). 무한 재전송으로 정상 항목까지 막히는 것을 피한다. *(설계자 판단)*
- 배포: SDK는 `1.0.0-SNAPSHOT`으로 로컬 `mvn install`해 ysg 3종이 참조한다. 이 계획은 SDK 변경, 설치, ysg 3종 재빌드까지 포함한다. k8s 배포와 Secret 주입은 5장 절차대로 사용자 확인 하에 진행한다.
- 키는 로그와 예외 메시지에 출력하지 않는다.

### 4.6 관리 API와 UI

API는 SUPER_ADMIN 전용이며 `/api/v1/admin/**` 아래라 기존 인터셉터 규칙을 그대로 적용받는다.
- `GET /api/v1/admin/projects/{key}/sdk-clients`: 클라이언트와 키의 상태, `prefix`, 마지막 사용 시각, 키 없는 요청 집계.
- `POST /api/v1/admin/projects/{key}/sdk-clients` `{envType, clientName}`: 클라이언트를 등록하고 첫 키를 발급한다. 응답에 원문 키가 한 번 포함된다.
- `POST …/sdk-clients/{id}/rotate` `{graceHours}`: 키를 교체한다. 응답에 새 원문 키가 포함된다.
- `POST …/sdk-clients/{id}/revoke`: 클라이언트와 모든 키를 즉시 폐기한다.
- 감사 액션: `SDK_CLIENT_CREATE`, `SDK_KEY_ROTATE`, `SDK_CLIENT_REVOKE`.
- 보관된(ARCHIVED) 프로젝트에서도 조회와 폐기는 허용한다. 등록과 교체는 409 `PROJECT_ARCHIVED`다. SDK 호출 자체는 보관 상태에서도 계속 동작한다(RBAC 설계 4.3과 같다).
- **UI:** 프로젝트 관리 화면에 "SDK 클라이언트" 탭을 둔다.
  - 발급 모달은 키를 한 번만 보여준다. 복사 버튼과 "이 창을 닫으면 다시 볼 수 없습니다" 경고를 둔다.
  - 교체와 폐기는 확인 대화상자를 거친다.
- **운영자 화면:** 클라이언트 이름, 상태, 마지막 접속 시각만 읽기 전용으로 노출한다. 대상은 해당 프로젝트 OPERATOR와 VIEWER다. 발급 버튼은 없다.

## 5. 전환 절차 (운영)

1. management-api를 PERMISSIVE로 배포한다(V8 적용).
2. SUPER_ADMIN이 클라이언트 4개를 등록한다: `ysg/DEV/ysg-batch`, `ysg/DEV/ysg-batch-households`, `ysg/DEV/ysg-batch-station-price`, `sample-service/DEV/sample-receiver-service`. 현재 운영 배포(`application-k8s.yml`)는 모두 DEV이며, PROD 클라이언트는 PROD 배포가 생길 때 등록한다.
3. 각 서비스에 k8s Secret `DARAM_SDK_CLIENT_KEY`를 넣고, 새 SDK 버전으로 재배포한다. 키 값은 사용자가 직접 넣는다.
4. 관리 화면에서 "키 없는 요청" 수가 24시간 동안 0인지 확인한다.
5. `daram.sdk-auth.mode=ENFORCE`로 바꿔 재배포한다.
6. 그 사이 시크릿 refId가 노출됐을 가능성에 대비해, 운영 시크릿 값 교체를 권고한다. 교체는 사용자가 판단한다.

## 6. 장애 대응과 안전 장치

- **키 저장소 조회 실패(DB 장애):** 인증을 실패로 처리한다(fail-closed, 503). SDK는 로컬 캐시로 버틴다.
- **잘못된 모드 값:** 기동에 실패한다. 오타가 조용히 PERMISSIVE로 동작하는 것을 막기 위해서다.
- **필터 적용 누락:** 새 SDK 경로가 생겨도 필터가 빠지지 않도록, `/api/v1/sync/**`와 `/api/v1/telemetry/**` 핸들러 전수에 대해 "키 없이 ENFORCE면 401" 커버리지 테스트를 둔다. RBAC의 `HandlerProjectScopeCoverageTest`와 같은 방식이다.

## 7. 테스트

- 키 발급: 원문은 한 번만 반환되고 해시만 저장되는지. `prefix` 중복이 없는지.
- 범위:
  - A의 키로 B의 snapshot, version, secret, configs, heartbeat, register, claim, report, telemetry를 호출하면 403 또는 404인지.
  - A의 키로 A를 호출하면 200인지.
- secret: 같은 refId라도 범위 밖이면 404인지.
- executions/report: 다른 프로젝트의 executionId로 보고하면 403인지.
- locks: 서로 다른 프로젝트가 같은 lockKey를 써도 독립인지.
- 교체: 유예 중에는 두 키 모두 200, 만료 뒤 기존 키는 401, 즉시 폐기 뒤에는 401인지.
- 모드: PERMISSIVE에서 키 없음 200과 집계 증가, ENFORCE에서 키 없음 401인지. 잘못된 키는 두 모드 모두 401인지.
- 커버리지: SDK 경로 핸들러 전수가 ENFORCE·키 없음에서 401인지.
- SDK: 헤더가 4개 클라이언트 모두에 붙는지. 키가 로그에 남지 않는지.
- 관리 API: 비 SUPER_ADMIN은 403인지. ARCHIVED 프로젝트 등록은 409인지. 프로젝트 영구 삭제 시 클라이언트와 키 행이 정리되는지.

## 8. 빌더에게 맡기는 것

- 필터 구현을 `OncePerRequestFilter`로 할지, 인터셉터로 할지. 단, 바디 기반 범위 검사는 컨트롤러나 서비스 계층에서 principal과 비교한다.
- 키 생성 문자 집합의 세부.
- UI 탭의 배치.

## 9. 문서

- PORTFOLIO.md: 기능 목록, 심층 분석(4요소), ADR(API 키 vs ServiceAccount vs mTLS, SHA-256 vs bcrypt), QA.
- docs/02: V7·V8, SDK 인증 흐름.
- docs/03: 서비스에 키를 넣는 방법.
- PORTFOLIO 3.2.1의 "SDK 경로 미인증" 단서를 제거한다.
