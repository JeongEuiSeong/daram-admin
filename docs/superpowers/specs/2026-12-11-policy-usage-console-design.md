# 설정 경계 C안: 서비스별 선언 정책을 관리 콘솔에 표시 + 배포 경고 설계

- 작성일: 2026-12-11
- 선행 작업: [설정 경계 B안 설계](file:///Users/jes/workspace/daram-admin/docs/superpowers/specs/2026-12-11-config-boundary-design.md) — SDK의 `DaramPolicy`/`DaramPolicyCatalog`, `SystemPolicyClient.report()`, `PolicyReconciler` 기동 요약 로그. lab 롤아웃 완료(ysg-batch 12개, ysg-api 2개 선언, STRICT).

## 1. 왜 하는가

B안에서는 "서비스가 코드에 선언했지만 다람에 없는 정책"과 "값 오류로 코드 기본값을 쓰는 정책"을 각 pod 로그(`[Daram 설정] … fallback=[…] missing=[…]`)로만 알 수 있다. 운영자는 콘솔에서 정책을 관리하는데, 그 정책을 어떤 서비스가 기대하는지 콘솔에서는 보이지 않는다. 그래서

1. 서비스가 기대하는 정책이 다람에 등록되지 않았거나 값이 잘못돼 기본값으로 돌고 있어도 로그를 뒤지기 전에는 모른다.
2. 운영자가 정책을 삭제하거나 이름을 바꿔 배포하면, 그 정책을 쓰던 서비스는 예외 없이 조용히 코드 기본값으로 바뀐다(B안의 비실패 원칙). 배포 전에 알 방법이 없다.

C안은 서비스가 하트비트로 **선언한 정책 키 목록**을 보내게 해서 이 두 가지를 콘솔에서 보이게 한다.

## 2. 목표 / 비목표 / 반목표

**목표**
- 정책 화면과 모니터링 화면에서 서비스(SDK 클라이언트)별로 "다람에 없음", "값 오류로 기본값 사용 중", "정상", "알 수 없음(구 SDK)"을 볼 수 있다.
- 배포 승인 화면(Draft Publish)에서, 이번 배포 후보(Draft)에 없는데 살아 있는 서비스가 선언한 정책이 있으면 **경고**한다. 배포는 막지 않는다.

**비목표**
- 배포 차단. (사용자 결정: 경고만. 차단은 쓰지 않는 정책 정리까지 막을 수 있어 제외)
- 정책 값·타입·범위를 서버가 검증하는 것. 서버는 키 이름만 안다. 값 오류 판정은 SDK가 한 결과(`fallback` 목록)를 그대로 받는다.
- 누락 정책을 콘솔에서 자동 등록하는 버튼(후속 과제 후보).
- 선언 전용 테이블·해시 기반 전송(B 방식, 사용자 결정으로 제외. 규모가 커지면 이전).

**반목표 (이렇게 되면 실패)**
- 하트비트가 이 기능 때문에 실패하거나 느려져 인스턴스가 끊긴 것처럼 보이는 것. 목록 검증 실패는 하트비트를 거부하지 않는다.
- 정책 **값**이 하트비트·DB·API 응답·로그 어디에든 실리는 것. 키 이름만 다룬다.
- 구 SDK(목록을 보내지 않음)를 "선언 0개 = 정상"으로 오인해 표시하는 것.

## 3. 접근 방식 (검토한 안)

| 안 | 내용 | 판단 |
|---|---|---|
| **A. 인스턴스 행에 저장 (채택)** | `runtime_instances`에 컬럼 2개를 추가하고 하트비트마다 덮어쓴다. 조회 시 최근 하트비트 인스턴스를 서비스 단위로 합친다 | 사용자 선택. 코드가 가장 적고 기존 하트비트 흐름에 얹힌다. pod가 죽으면 선언도 자연히 빠진다. 15초마다 키 목록을 보내지만 14개 규모에서 수백 바이트 |
| B. 선언 전용 테이블 + 해시 | (프로젝트, 환경, 서비스, 키) 테이블, 목록 변경 시에만 전송 | 정규화·전송량은 유리하나 해시 재동기화·죽은 서비스 정리·테이블 추가로 코드가 2배 가까이 됨. 규모가 커지면 이전 |
| C. SDK가 누락 목록만 계산해 전송 | 서버는 표시만 | 서버가 선언 목록을 몰라 배포 경고를 만들 수 없음. 제외 |

## 4. 설계

### 4.1 SDK (daram-sdk-spring-boot-starter)

`ConfigurationSyncClient`의 하트비트 본문에 두 필드를 추가한다.

- `declaredPolicyKeys: List<String>` — `SystemPolicyClient.declaredKeys()` 정렬 목록. 카탈로그가 없으면 빈 목록(`[]`). **`null`은 보내지 않는다**(null은 "구 SDK"를 뜻하게 서버가 해석한다).
- `fallbackPolicyKeys: List<String>` — `report().usingFallback()` 중 **스냅샷에 정책 항목이 있는데** 코드 기본값을 쓰는 키(= 값 오류: INVALID/OUT_OF_RANGE, 또는 빈 값). 스냅샷에 아예 없는 키는 서버가 직접 계산하므로 여기서 빼서 두 목록의 의미를 분리한다. 스냅샷이 아직 없으면 빈 목록.

`report()`가 예외를 던지거나 null이면 두 필드를 빈 목록 대신 **생략(null)** 해 서버가 "알 수 없음"으로 보이게 한다. 하트비트 자체는 반드시 나간다. 하트비트마다 `report()`를 부르는 비용은 버전별 캐시로 작다(B안 Task 3).

### 4.2 관리 API (daram-management-api)

**마이그레이션 V9** (`V9__instance_policy_report.sql`)
- `runtime_instances.declared_policy_keys TEXT NULL` — JSON 배열 문자열.
- `runtime_instances.fallback_policy_keys TEXT NULL` — JSON 배열 문자열.
- NULL = 보고 없음(구 SDK 또는 보고 실패). 기존 행은 NULL로 남는다.

**하트비트 수신** (`RuntimeSyncController.heartbeat`)
- `HeartbeatRequest`에 `List<String> declaredPolicyKeys`, `List<String> fallbackPolicyKeys` 추가.
- 정제: null/공백 항목 제거, trim, 중복 제거, 정렬. 각 키 최대 128자, 목록 최대 500개. 초과분은 잘라 저장하고 WARN 로그(키 이름·개수만, 인스턴스 ID 포함). **검증 실패로 하트비트를 거부하지 않는다.**
- 필드가 null이면 해당 컬럼을 **NULL로 덮어쓴다**(구 SDK로 롤백된 인스턴스가 이전 보고를 계속 달고 있지 않도록).

**조회 API** `GET /api/v1/projects/{projectKey}/policy-usage?envType=DEV`
- 권한: 프로젝트 VIEWER 이상(기존 `SdkClientViewController`와 같은 RBAC 판정·프로젝트 격리 규칙. `HandlerProjectScopeCoverageTest` 전수 검사 대상에 포함되어야 한다).
- 대상 인스턴스: 해당 프로젝트·환경에서 `last_heartbeat_at`이 **최근 5분 이내**인 행(하트비트 주기 15초의 20배. `runtime_instances.status`는 현재 항상 ACTIVE라 쓰지 않는다).
- 응답: 서비스(`client_name`, null이면 `"(이름 없음)"`)별 1행

```json
{
  "envType": "DEV",
  "snapshotVersion": 11,
  "clients": [
    {
      "clientName": "ysg-batch",
      "liveInstances": 1,
      "reportingInstances": 1,
      "declaredKeys": ["APT_API_MODE", "..."],
      "missingKeys": [],
      "fallbackKeys": [],
      "lastHeartbeatAt": "2026-12-11T03:46:36Z"
    }
  ]
}
```

- `declaredKeys`/`fallbackKeys`: 보고한 인스턴스들의 합집합(롤아웃 중 버전이 섞여도 놓치지 않도록).
- `missingKeys`: `declaredKeys` 중 해당 프로젝트·환경의 **최신 배포 스냅샷** `systemPolicies`에 키가 없는 것. 스냅샷이 없으면 전부 누락.
- `reportingInstances == 0`이면 목록은 빈 배열이고 UI는 "알 수 없음"으로 표시.
- 응답에 정책 값은 없다.

### 4.3 관리 콘솔 (daram-admin-ui)

**정책 화면 (`SystemPoliciesPage`)** — 상단에 "서비스가 기대하는 정책" 패널, 정책 행에 사용 서비스 배지.

```
┌ 서비스가 기대하는 정책 ─────────────────────────────── DEV · 스냅샷 v11 ┐
│ ysg-batch   정상 (선언 12)                                                 │
│ ysg-api     ⚠ 다람에 없음 1: YSG_API_FOO   ⚠ 값 오류로 기본값 1: YSG_API_BAR │
│ legacy-svc  알 수 없음 (구 SDK 또는 보고 없음)                               │
└────────────────────────────────────────────────────────────────────────────┘
 정책 키                       현재 값   …   사용 서비스
 APT_API_MODE                  live      …   [ysg-batch]
 YSG_API_CORS_ALLOWED_ORIGINS  …         …   [ysg-api]
 OLD_POLICY                    …         …   (선언한 서비스 없음)
```

**모니터링 화면 (`MonitoringPage`)** — 기존 "SDK 클라이언트" 표에 "정책 상태" 열 추가: `정상` / `누락 n` / `기본값 n` / `알 수 없음`. 표 행과 policy-usage 응답은 `clientName`으로 맞춘다.

**배포 승인 화면 (`DraftPublishPage`)** — 기존 변경 요약(`ConfigDiffView`) 위에 경고 상자. Draft JSON의 `systemPolicies` 키 집합과 policy-usage의 `declaredKeys`를 비교한다(클라이언트 계산, 기존 `configDiff.ts`와 같은 방식).

```
⚠ 이 배포 후 서비스가 기대하는 정책이 없어집니다 (배포는 가능합니다)
  · ysg-batch: APT_SYNC_MAX_RANGE_MONTHS  ← 이번 변경으로 삭제
  · ysg-api:   YSG_API_FOO               ← 이미 다람에 없음
  삭제된 정책은 해당 서비스에서 코드 기본값으로 동작합니다.
```

- "이번 변경으로 삭제"(최신 스냅샷에는 있고 Draft에는 없음)와 "이미 다람에 없음"(둘 다 없음)을 구분 표시한다. 경고 대상이 없으면 상자를 그리지 않는다.
- 정책 **이름 변경**은 삭제+추가로 나타나므로 같은 경고가 뜬다(별도 처리 없음).
- 승인자(4-eyes)도 같은 화면을 보므로 별도 처리 없음.
- policy-usage 조회 실패 시 경고 상자 대신 "서비스 정책 사용 현황을 불러오지 못했습니다" 한 줄을 표시하고 배포는 그대로 가능.

### 4.4 문서

- `docs/05-configuration-boundary.md`: §6 아래 "콘솔에서 보기" 절(세 화면, 상태 의미, 5분 기준).
- 로드맵의 C안 항목을 완료로 갱신.
- PORTFOLIO: 기능 목록 행, §3.2.6 확장(또는 소절), ADR(인스턴스 행 저장 A안, 경고만), QA 수치.

## 5. 장애·경계 상황

| 상황 | 동작 |
|---|---|
| 구 SDK 인스턴스(필드 없음) | 컬럼 NULL → "알 수 없음" |
| 카탈로그 없는 새 SDK 서비스 | `declaredKeys=[]` → "선언 0 (정상)" |
| 같은 서비스 인스턴스가 롤아웃 중 2개 | 합집합으로 표시, `liveInstances=2` |
| 서비스가 내려감 | 5분 뒤 목록에서 사라짐 |
| 키 없는 하트비트(PERMISSIVE 프로젝트) | `client_name` 없음 → "(이름 없음)" 묶음 |
| 비정상적으로 긴 목록 | 500개·128자로 잘라 저장 + WARN, 하트비트 성공 |
| 스냅샷 미배포 프로젝트 | 선언 키 전부 `missing` |
| policy-usage 조회 실패 | 화면 경고 영역만 실패 문구, 나머지 기능 정상 |

## 6. 결정 사항 요약

- 사용자 결정: 범위 = 표시 + 배포 경고(차단 없음). 저장 = A안(인스턴스 행).
- 나의 판단(바로잡을 수 있음):
  - 생존 기준 5분.
  - `fallbackPolicyKeys`는 "스냅샷에 있으나 값 오류"만 담는다(누락과 분리).
  - 목록 상한 500개·키 128자, 초과 시 잘라서 저장(거부하지 않음).
  - 보고 null은 컬럼을 NULL로 덮어쓴다.
  - policy-usage는 VIEWER+ 읽기 전용, 새 컨트롤러로 둔다.
  - Draft 경고는 클라이언트에서 계산.
  - 모니터링 표에서 등록은 됐지만 살아 있는 인스턴스가 없는 SDK 클라이언트는 "알 수 없음"으로 표시.
  - 키 없는 하트비트가 기존 `client_name`을 지우지 않는 현행 동작은 유지.

## 7. 빌더에게 맡기는 것

- 컨트롤러·서비스 클래스 이름과 패키지 배치(기존 관례 따름).
- JSON 컬럼 직렬화 방식(Jackson으로 TEXT 저장, 기존 `metrics_json` 관례 참고).
- UI 컴포넌트 분리 방식과 배지 스타일(기존 Tailwind 패턴).
- 5분 기준을 상수로 둘지 설정으로 둘지.
