# 설정 경계(k8s ↔ 다람) 정의 및 SDK 강제 — 설계

- 작성일: 2026-12-11
- 범위: daram-admin(SDK 스타터, 문서), ysg-batch, ysg-api, daram-gitops, sample-receiver-service
- 선택한 안: **B (기동 시 위치 검사 + 정책 선언)**. C(관리 콘솔에 "기대 정책 누락" 표시)는 후속 과제.

## 1. 왜 하는가

SDK 소비 서비스(ysg-batch, ysg-api)의 설정이 세 곳에 기준 없이 흩어져 있다.

| 위치 | 현재 들어 있는 것 |
|---|---|
| k8s (Secret·env) | DB 접속 정보(`ysg-*-secret`), `DARAM_SDK_CLIENT_KEY`, 프로필, TZ, JVM 옵션 |
| 다람 (스냅샷·시크릿) | 외부 API 정의(`molit-openapi`)와 API 키(`DB_ENCRYPTED`), 운영 정책 14개, 배치 스케줄 |
| 이미지 내부 yml·코드 | `daram.sdk.env-type: DEV`, `management-url`(k8s 프로필 yml에 하드코딩), 정책 기본값(`ysg.batch.default-api-mode: mock`, `default-num-of-rows`, `ApiPolicies.DEFAULT_CORS_ORIGINS` 등), 정책 키 이름 일부(`ysg.batch.mode-policy-key`) |

이로 인해 (1) 같은 이미지를 PROD로 승격하려면 재빌드가 필요하고, (2) 비밀값이 왜 두 곳에 나뉘는지 근거가 없고, (3) 정책 기본값이 다람과 yml/코드에 이중 정의되어 다람 미연결 시 어떤 값으로 도는지 드러나지 않는다.

**성공 기준:** 새 서비스를 붙이는 사람이 문서 하나로 값의 위치를 판단할 수 있고, 위치가 틀리면 SDK가 기동 시 알려 주며(또는 막으며), 정책 기본값은 코드 한 곳에만 존재하고 "기본값으로 동작 중"인 상태가 로그로 보인다.

## 2. 목표 / 비목표 / 반목표

- **목표**
  1. 경계 기준을 문서로 정의한다(`docs/05-configuration-boundary.md`).
  2. ysg-batch, ysg-api, sample-receiver-service 설정을 기준에 맞게 옮긴다.
  3. SDK가 기준을 기동 시 검사하고, 정책을 선언형으로 읽게 한다.
- **비목표**
  - 관리 API·UI·DB 변경(C안). 후속 과제로 `docs/04-roadmap-and-next-steps.md`에 기록한다.
  - 비밀값 위치의 자동 판별(SDK가 알 수 없음 → 문서·리뷰로 다룸).
  - DB 접속 정보 등 SDK 외 Spring 설정의 강제.
- **반목표(이렇게 되면 실패)**
  - 다람 장애·미연결 시 서비스가 기동하지 못하거나 정책 누락으로 죽는 것. 정책 누락은 경고일 뿐 실패가 아니다.
  - 로컬 개발(`./mvnw spring-boot:run`)이 env 없이 돌지 못하게 되는 것.
  - 기존 `getString(key, default)` 호출이 갑자기 깨지는 것(점진 이전).

## 3. 경계 기준 (문서의 핵심)

판단 질문 두 개로 위치를 정한다.

1. **"다람에 연결하기 전에 필요한가, 또는 배포 환경마다 달라지는가?"** → **k8s**
   - 서비스 정체성 중 환경별 값: `daram.sdk.env-type`, `daram.sdk.management-url`
   - 부트스트랩 자격증명: `DARAM_SDK_CLIENT_KEY`, DB 접속 정보
   - 프로세스·인프라: 프로필, TZ, JVM 옵션, 리소스, 포트
   - 예외: `daram.sdk.project-key`는 서비스 고유 값(환경 무관)이라 이미지 yml에 둬도 된다.
2. **"실행 중에 운영자가 승인·감사를 거쳐 재시작 없이 바꾸는 값인가?"** → **다람**
   - 운영 정책(모드, 한도, 범위, CORS, 캐시 시간), 피처 플래그, 배치 스케줄
   - 외부 연동 정의와 그 자격증명(외부 API 키 — 교체·감사·4-eyes 대상)
3. **어느 쪽도 아닌 코드 상수·기술 튜닝**(락 TTL, 하트비트 주기 등 배포로만 바꾸는 값) → 이미지 yml 허용.
4. **정책 기본값**은 코드의 정책 선언 한 곳에만 둔다(yml·별도 상수 금지). 기본값은 "다람 미연결·정책 미등록 시 안전한 값"이어야 한다.

비밀값 정리: DB 비밀번호·SDK 키 = k8s Secret(연결 전 필요). 외부 API 키 = 다람 시크릿(업무 호출 시 필요, 운영 교체 대상). 현재 배치가 이미 이 기준과 일치한다.

## 4. 접근안 (검토한 3안)

| 안 | 내용 | 장점 | 단점 |
|---|---|---|---|
| A | 기동 시 값의 출처만 검사 | 작고 확실 | 기본값 이중 정의 문제 그대로 |
| **B (선택)** | A + 정책 선언(키·타입·기본값·범위를 코드 한 곳에) + 누락 로그 노출 | SDK만 변경, 이중 정의 제거, 기본값 동작이 보임 | 소비 서비스 코드 이전 필요 |
| C (후속) | B + 하트비트로 선언 목록 전송, 관리 콘솔에 누락 표시 | 운영자가 바로 봄 | 관리 API·UI·마이그레이션까지 확대 |

사용자가 B를 선택했고, C는 후속 과제로 남긴다.

## 5. SDK 설계 (B)

### 5.1 출처 검사 (`ConfigBoundaryVerifier`)
- 모드: `daram.sdk.config-boundary.mode` = `OFF | WARN | STRICT`, 기본 `WARN`.
- 검사 대상(배포 환경일 때만): `daram.sdk.env-type`, `daram.sdk.management-url`, `daram.sdk.client-key`. 이 값들이 이미지 내부 리소스(`classpath:` 설정 파일 — Spring `Origin`/PropertySource 이름으로 판별)에서 왔으면 위반. 환경 변수·시스템 프로퍼티·외부 설정(ConfigMap 마운트 등 classpath 밖)에서 왔으면 통과.
- 배포 환경 판별: `KUBERNETES_SERVICE_HOST` 환경 변수 존재(모든 pod에 자동 주입). `daram.sdk.config-boundary.deployed=true|false`로 강제 지정 가능(테스트·비k8s 배포용).
- 위반 시: WARN → 위반 항목마다 기동 시 WARN 1회(키 이름과 출처만, 값은 로그 금지). STRICT → 위반 목록을 담아 기동 실패. 로컬(배포 아님)은 검사하지 않는다.
- `client-key` 미설정은 기존처럼 WARN(검사 대상은 "있는데 이미지에서 왔다"는 경우).

### 5.2 정책 선언 (`DaramPolicy<T>` / `DaramPolicyCatalog`)
- 서비스는 정책을 타입 있는 상수로 선언한다. 예:
  `DaramPolicy<Integer> NUM_OF_ROWS = DaramPolicy.ofInt("APT_API_NUM_OF_ROWS", 1000).range(1, 1000);`
  지원 타입: String, Integer, Long, Double, Boolean, Duration(초), 문자열 목록(쉼표 구분), Enum. 범위·허용값 검증(기존 ysg `BoundedPolicy` 대체).
- 서비스는 선언 목록을 빈으로 등록한다: `@Bean DaramPolicyCatalog ysgBatchPolicies()`. 여러 빈 허용(합집합), 같은 키를 다른 타입·기본값으로 두 번 선언하면 기동 실패(선언 충돌은 코드 버그).
- 읽기: `SystemPolicyClient.get(DaramPolicy<T>)` → 스냅샷 값을 타입 변환·검증해 반환. 값이 없거나 변환·검증 실패면 선언된 기본값 반환 + 키별 WARN(1회 또는 값이 바뀔 때만).
- 기존 `getString/getInt/...(key, default)`는 `@Deprecated`로 유지(동작 불변). 카탈로그에 없는 키를 읽으면 키별 WARN 1회("미선언 정책 읽기"). 모드와 무관하게 실패시키지 않는다.

### 5.3 누락 노출
- 기동 직후와 스냅샷 갱신 시 카탈로그의 각 키가 스냅샷에 있는지 대조한다. 없으면 WARN(키 목록), 다시 생기면 INFO.
- **노출 방식(사용자 결정, §9): 로그로만.** Actuator health에 상세를 싣지 않는다(HealthIndicator 등록 안 함). 기동 시 1회 요약 로그(INFO: 경계 모드, 위반 0건/N건, 스냅샷 버전, 코드 기본값 사용 키 목록)와 변화 시 WARN/INFO로 확인한다. 확인 방법은 `kubectl logs`. 로그에는 키 이름·출처만 남기고 값은 남기지 않는다.

## 6. 클라이언트 이전

- **ysg-batch / ysg-api**
  - gitops Deployment env에 `DARAM_SDK_ENV_TYPE=DEV`, `DARAM_SDK_MANAGEMENT_URL=http://daram-management-api:8080` 추가. `application-k8s.yml`의 하드코딩 제거. `application.yml`의 로컬 기본값은 유지(로컬은 검사 대상 아님).
  - 정책 읽기를 카탈로그 선언으로 이전(ysg 14개 키 전부). `ysg.batch.default-*`, `mode-policy-key` 등 yml 항목과 `ApiPolicies.DEFAULT_*` 상수·`BoundedPolicy` 제거.
  - 새 SDK로 재빌드·배포 후 기동 요약 로그 확인, 이상 없으면 `daram.sdk.config-boundary.mode=STRICT`(gitops env).
- **sample-receiver-service**: `rate_limit_tps` 선언 이전(로컬 전용 데모라 배포 env 변경 없음).
- 다람 스냅샷 자체(정책 14개, 외부 API 키 위치)는 이미 기준에 맞아 변경 없음.

## 7. 순서
1. 기준 문서(`docs/05-configuration-boundary.md`) + roadmap에 C안 기록.
2. SDK 변경(5.1~5.3) + 테스트.
3. ysg-batch, ysg-api, sample-receiver 이전 → gitops env → 배포·확인 → STRICT.
각 외부 저장소 푸시·배포는 사용자 승인 후 진행한다.

## 8. 빌더 검토 반영 결정 (작성자 판단)

1. **플레이스홀더 판정:** 원문이 classpath yml이어도 값이 `${ENV:default}` 플레이스홀더이고 참조 env/시스템 프로퍼티가 실제로 존재해 그 값으로 해석됐으면 **통과**. 플레이스홀더의 기본값(`:` 뒤)이 쓰였거나 리터럴이면 **위반**. 따라서 로컬 기본값은 `application.yml`의 플레이스홀더 기본값으로 유지한다(로컬은 검사 대상 아님).
2. **환경 변수 이름(정정):** Spring relaxed binding은 `daram.sdk.env-type`에 대해 `DARAM_SDK_ENVTYPE`과 `DARAM_SDK_ENV_TYPE`을 모두 받는다(운영 중인 ysg-batch가 yml 참조 없이 `DARAM_SDK_CLIENT_KEY`로 키를 받고 있는 것이 근거). 따라서 표준 변수는 `DARAM_SDK_ENV_TYPE`, `DARAM_SDK_MANAGEMENT_URL`, `DARAM_SDK_CLIENT_KEY`, `DARAM_SDK_CONFIG_BOUNDARY_MODE`이고, 소비 서비스 `application.yml`은 로컬 기본값을 리터럴로 두면 된다(env가 우선). 기존 `${DARAM_MANAGEMENT_URL:...}` 형태 참조는 1항 규칙으로 판정하되, 이전 시 표준 이름으로 바꾼다.
3. **값 해석 순서:** 스냅샷 `currentValue` → 스냅샷 `defaultValue`(둘 다 다람이 준 값) → 코드 선언 기본값. `policiesUsingFallback`은 **코드 기본값을 쓴 경우**만(키 없음, 두 값 모두 null, 변환·검증 실패). 검증 실패는 별도 WARN에 사유를 남긴다.
4. **14개 키 목록:** 기준은 "현재 다람 스냅샷(ysg/DEV v9 이후) ∩ 코드에서 읽는 키". 이전 시 기존 코드·yml 기본값과 범위를 **그대로 보존**한다(동작 불변 리팩터링). 목록 표는 구현 계획에서 코드 조사로 확정한다.
5. **JSON 타입:** `DaramPolicy.ofJson(key, Class<T>, default)`도 지원한다(소비 서비스는 현재 미사용이지만 기존 `getJson` 대체 경로 필요).
6. **ysg-api CORS 기본값:** 운영 도메인 목록 기본값은 유지한다(코드 한 곳이면 원칙 충족, 제한적 목록이라 안전). 요청 경로 호출을 고려해 `get()`은 스냅샷 버전별로 변환 결과를 캐시한다.
7. **Actuator:** §9 결정에 따라 HealthIndicator를 만들지 않으므로 SDK에 actuator 의존성을 추가하지 않는다.
8. **검사 시점:** 애플리케이션 컨텍스트 준비 후(Environment·Origin 조회 가능 시점) SDK 자동 구성 빈 초기화에서 1회. STRICT 실패는 기동 예외.
9. **gitops 순서·위치:** `DARAM_SDK_ENV_TYPE`·`DARAM_SDK_MANAGEMENT_URL`은 환경별 값이므로 **overlay(lab)** 에 둔다. 순서: (1) overlay에 env 추가(구 이미지에도 무해) → (2) 새 SDK·정리된 yml로 이미지 재빌드·태그 갱신 → (3) 기동 요약 로그 확인 → (4) overlay의 `DARAM_SDK_CONFIG_BOUNDARY_MODE`를 `STRICT`로.

## 9. 사용자 결정
- **health 상세 노출 범위 → 1번 "로그로만"** (2026-12-11). 외부 공개 가능성이 있는 `/actuator/health`에 정책 키·설정 출처를 싣지 않는다. 내부 전용 포트안·현 경로 노출안은 채택하지 않음.

## 10. 빌더 재량
- 클래스·패키지 이름, 타입 변환 구현, 경고 로그 문구.
- `Origin` 판별 세부(어떤 PropertySource를 "이미지 내부"로 볼지) — 단 위 기준(classpath 리소스 = 이미지)을 지킨다.
- 요약 로그 문구·형식.
