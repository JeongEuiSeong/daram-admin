# 05. 설정 경계 기준 (k8s ↔ 다람)

SDK를 쓰는 서비스(예: ysg-batch, ysg-api)의 설정 값이 **어디에 있어야 하는지**를 정하는 운영자·개발자용 기준 문서입니다. 설계 배경은 [설계 스펙](file:///Users/jes/workspace/daram-admin/docs/superpowers/specs/2026-12-11-config-boundary-design.md)을 참고하세요.

---

## 1. 판단 질문 두 개

값 하나를 어디에 둘지는 아래 순서대로 묻습니다.

1. **"다람에 연결하기 전에 필요한가, 또는 배포 환경마다 달라지는가?"** → **k8s** (환경 변수, Secret, ConfigMap)
   - 환경별 서비스 정체성: `daram.sdk.env-type`, `daram.sdk.management-url`
   - 부트스트랩 자격증명: `DARAM_SDK_CLIENT_KEY`, DB 접속 정보
   - 프로세스·인프라: 프로필, TZ, JVM 옵션, 리소스, 포트
   - 예외: `daram.sdk.project-key`는 서비스 고유 값(환경 무관)이므로 이미지 yml에 둬도 됩니다.
2. **"실행 중에 운영자가 승인·감사를 거쳐 재시작 없이 바꾸는 값인가?"** → **다람** (정책·시크릿·스케줄)
   - 운영 정책(모드, 한도, 범위, CORS, 캐시 시간), 피처 플래그, 배치 스케줄
   - 외부 연동 정의와 그 자격증명(외부 API 키: 교체·감사·4-eyes 대상)
3. **어느 쪽도 아닌 코드 상수·기술 튜닝**(락 TTL, 하트비트 주기 등 배포로만 바꾸는 값) → **이미지 내부 yml** 허용.
4. **정책 기본값**은 코드의 정책 선언 **한 곳에만** 둡니다(yml·별도 상수 금지). 기본값은 "다람 미연결·정책 미등록 시에도 안전한 값"이어야 합니다.

### 비밀값 정리

| 비밀값 | 위치 | 이유 |
| :--- | :--- | :--- |
| DB 비밀번호, SDK 클라이언트 키 | k8s Secret | 다람에 연결하기 전에 필요 |
| 외부 API 키 | 다람 시크릿 | 업무 호출 시점에 필요하고, 운영 중 교체·감사 대상 |

> 문서·매니페스트·로그 예시에는 실제 비밀값을 절대 적지 않습니다. 아래 예시도 모두 `secretKeyRef` 참조이거나 자리표시자입니다.

---

## 2. 판단 예시

| 값 | 위치 | 근거 |
| :--- | :--- | :--- |
| DB 비밀번호 | k8s Secret | 다람 연결 전에 필요한 부트스트랩 자격증명 |
| 외부 API 키 (예: 공공데이터 API) | 다람 시크릿 | 업무 호출 시 필요, 교체·감사·4-eyes 대상 |
| 분산 락 TTL | 이미지 yml | 배포로만 바꾸는 기술 튜닝 값 |
| CORS 허용 출처 | 다람 정책 | 운영자가 재시작 없이 승인 후 바꾸는 운영 정책 |
| `daram.sdk.env-type` | k8s 환경 변수 | 같은 이미지를 환경별로 승격하려면 배포 시점에 결정되어야 함 |
| `daram.sdk.project-key` | 이미지 yml | 서비스 고유 값이라 환경마다 달라지지 않음 |

---

## 3. 표준 환경 변수 4개

| 환경 변수 | 대응 프로퍼티 | 설명 |
| :--- | :--- | :--- |
| `DARAM_SDK_ENV_TYPE` | `daram.sdk.env-type` | `DEV` / `STG` / `PROD` 등 배포 환경 |
| `DARAM_SDK_MANAGEMENT_URL` | `daram.sdk.management-url` | 다람 관리 API 주소 |
| `DARAM_SDK_CLIENT_KEY` | `daram.sdk.client-key` | SDK 클라이언트 키 (Secret 참조) |
| `DARAM_SDK_CONFIG_BOUNDARY_MODE` | `daram.sdk.config-boundary.mode` | `OFF` / `WARN` / `STRICT` |

`ENV_TYPE`과 `MANAGEMENT_URL`은 환경별 값이므로 gitops **overlay(환경별)** 에 둡니다. 소비 서비스의 `application.yml`에는 로컬 개발용 기본값을 리터럴로 두면 되고, 환경 변수가 우선합니다.

예시 Deployment `env` 조각:

```yaml
env:
  - name: DARAM_SDK_ENV_TYPE
    value: "DEV"
  - name: DARAM_SDK_MANAGEMENT_URL
    value: "http://daram-management-api:8080"
  - name: DARAM_SDK_CLIENT_KEY
    valueFrom:
      secretKeyRef:
        name: my-service-daram-sdk-secret   # 실제 키 값은 Secret에만 존재
        key: client-key
  - name: DARAM_SDK_CONFIG_BOUNDARY_MODE
    value: "WARN"
```

---

## 4. 기동 시 위치 검사 (`config-boundary.mode`)

배포 환경(pod 안, `KUBERNETES_SERVICE_HOST` 존재)에서만 동작합니다. 로컬 실행은 검사 대상이 아닙니다. 강제로 지정하려면 `daram.sdk.config-boundary.deployed=true|false`를 사용합니다(테스트·비k8s 배포용).

검사 대상은 `env-type`, `management-url`, `client-key` 세 값이 **이미지 내부(`classpath:` 설정 파일)에서 왔는지**입니다. 환경 변수·시스템 프로퍼티·외부 마운트 설정에서 왔으면 통과입니다. yml에 `${ENV:default}` 플레이스홀더가 있어도 참조한 환경 변수가 실제로 존재해 그 값으로 해석되면 통과이고, 기본값(`:` 뒤)이 쓰였거나 리터럴이면 위반입니다.

| 모드 | 동작 |
| :--- | :--- |
| `OFF` | 검사하지 않음 |
| `WARN` (기본) | 위반 항목마다 기동 시 WARN 1회(키 이름과 출처만, 값은 로그에 남기지 않음). 기동은 계속 |
| `STRICT` | 위반 목록을 담아 기동 실패 |

**지원하는 플레이스홀더 형태와 판정 세부:**

- 값 **전체가** 하나의 `${ENV_NAME:default}` 또는 `${ENV_NAME}`일 때만 플레이스홀더로 봅니다. `http://${HOST}:8080`처럼 문자열 중간에 있는 플레이스홀더는 리터럴로 취급합니다(이미지 내부 파일이면 위반).
- 참조 이름은 **정확히 같은 이름**의 환경 변수 또는 시스템 프로퍼티가 있는지로 확인합니다(relaxed binding 변환 없음).
- `${X:default}`에서 `X`가 설정되지 않아 기본값이 쓰이면, 그 설정 파일이 외부 마운트 파일이어도 위반입니다.
- 사용자가 `ConfigBoundaryVerifier` 빈을 직접 정의하면 SDK 기본 빈을 대체합니다. 이 경우 기동 시 `enforce()` 호출(STRICT 기동 실패 포함)은 사용자 책임입니다.

### WARN → STRICT 전환 절차

1. overlay에 표준 환경 변수(`DARAM_SDK_ENV_TYPE`, `DARAM_SDK_MANAGEMENT_URL`)를 추가합니다(구 이미지에도 무해).
2. 새 SDK와 정리된 yml(하드코딩 제거)로 이미지를 재빌드·배포합니다.
3. 기동 요약 로그에서 `violations=0`을 확인합니다(6절).
4. overlay의 `DARAM_SDK_CONFIG_BOUNDARY_MODE`를 `STRICT`로 바꾸고 재배포합니다.

STRICT 실패 시 롤백은 값을 `WARN`으로 되돌리는 것으로 충분합니다.

**롤아웃 주의:**

- gitops overlay의 `env`를 바꾸면 Deployment 템플릿이 바뀌어 **pod가 재시작**됩니다. 배치 실행 시간대를 피해 반영합니다.
- 소비 서비스 CI가 새 SDK로 빌드하려면 **daram-admin의 SDK 변경이 먼저 `main`에 머지**되어 있어야 합니다.

---

## 5. 정책 선언과 기본값

정책은 타입 있는 상수로 **코드 한 곳에** 선언합니다(범위·허용값 검증 포함).

```java
public static final DaramPolicy<Integer> NUM_OF_ROWS =
        DaramPolicy.ofInt("APT_API_NUM_OF_ROWS", 1000).range(1, 1000);

@Bean
DaramPolicyCatalog myServicePolicies() {
    return DaramPolicyCatalog.of(NUM_OF_ROWS /* , 다른 선언들 */);
}
```

- 지원 타입: String, Integer, Long, Double, Boolean, Duration(초), 문자열 목록(쉼표 구분), Enum, JSON(`DaramPolicy.ofJson`).
- 읽기: `SystemPolicyClient.get(NUM_OF_ROWS)`. 값 해석 순서는 스냅샷 `currentValue` → 스냅샷 `defaultValue` → 코드 선언 기본값입니다.
  - `currentValue`가 `null`일 때만 다람 `defaultValue`로 넘어갑니다. `currentValue`가 **빈 문자열(공백)**이면 값 없음으로 보고 다람 `defaultValue`를 거치지 않고 **바로 코드 기본값**을 씁니다(기존 getter와 동일).
- 값이 없거나 변환·검증에 실패하면 선언한 기본값으로 동작하고 키별 WARN이 남습니다. **정책 누락은 경고일 뿐 기동 실패가 아닙니다.** 다람이 연결되지 않아도 서비스는 선언 기본값으로 뜹니다.
- 같은 키를 다른 타입·기본값으로 두 번 선언하면 기동 실패합니다(코드 버그).
- 기존 `getString/getInt(key, default)`는 `@Deprecated`로 유지되며 동작은 같습니다. 카탈로그에 없는 키를 읽으면 키별 WARN 1회가 남습니다.

---

## 6. 기동 요약 로그 읽는 법

상태는 **로그로만** 노출합니다(Actuator health에 정책 키·설정 출처를 싣지 않음). 기동 시 INFO 1줄을 **첫 스냅샷 동기화 시도 이후**에 남깁니다(동기화 리스너가 먼저 실행되도록 순서를 고정). 다람에 연결되지 않으면 동기화 타임아웃 뒤에 `snapshotVersion=none`으로 출력되며, 이는 실제 상태 그대로입니다. 요약 전에 도착한 스냅샷 갱신은 별도 로그 없이 요약에 반영됩니다.

```
[Daram 설정] boundary={mode} deployed={bool} violations={n} snapshotVersion={v|none} declared={n} fallback={keys} missing={keys}
```

```bash
kubectl logs deploy/<서비스명> | grep "Daram 설정"
```

| 필드 | 의미 |
| :--- | :--- |
| `boundary` | 현재 모드 (`OFF`/`WARN`/`STRICT`) |
| `deployed` | 배포 환경으로 판정되었는지 (`false`면 검사 생략) |
| `violations` | 이미지 내부에서 온 것으로 판정된 값의 수. STRICT 전환 전 `0`이어야 함 |
| `snapshotVersion` | 받은 다람 스냅샷 버전. 아직 못 받았으면 `none` |
| `declared` | 코드에 선언된 정책 수 |
| `fallback` | 코드 기본값으로 동작 중인 정책 키 목록 |
| `missing` | 선언했지만 스냅샷에 없는 정책 키 목록 |

`fallback`/`missing`에 키가 보이면 다람 콘솔에 해당 정책을 등록할지 판단합니다. 이후 스냅샷 갱신으로 해소되면 INFO로 복구가 기록됩니다. 로그에는 키 이름과 출처만 남고 값은 남지 않습니다.

---

## 7. 콘솔에서 보기

로그 외에 관리 콘솔에서도 서비스별 정책 사용 현황을 볼 수 있습니다. SDK가 하트비트에 **정책 키 이름만** 실어 보내고(값은 보내지 않음), 관리 API가 `runtime_instances`에 저장해 집계합니다. 최근 **5분 안에 하트비트를 보낸 인스턴스**만 살아 있는 것으로 보고, 서비스(`client_name`)별로 묶어 인스턴스들의 선언·기본값 키를 합집합으로 계산합니다. 키 없는 하트비트(PERMISSIVE)는 "(이름 없음)" 한 묶음으로 보입니다. 서비스가 내려가 5분이 지나면 목록에서 사라집니다.

| 화면 | 보이는 것 |
| :--- | :--- |
| 운영 설정값(구 System Policies) | 상단 "서비스가 기대하는 정책" 패널(서비스별 상태·누락·기본값 키)과 정책 행의 "사용 서비스" 열. 조회 중에는 `—`, 실패하면 `조회 실패`로 표시하며, 그동안 "선언한 서비스 없음"이라고 단정하지 않습니다 |
| 호출 기록 | 연결된 서비스(SDK 클라이언트) 표의 "정책 상태" 열 |
| 설정 변경·배포 | 변경 요약 위의 경고 상자. 이번 Draft 배포로 서비스가 기대하는 정책이 사라지면 `이번 변경으로 삭제`(최신 스냅샷엔 있고 Draft엔 없음)와 `이미 다람에 없음`(둘 다 없음)으로 구분해 알립니다. **경고일 뿐 배포를 막지 않으며**, 사용 현황 조회가 실패해도 배포는 그대로 가능합니다 |

정책 상태는 네 가지입니다.

| 상태 | 의미 |
| :--- | :--- |
| 정상 | 선언한 정책이 모두 최신 스냅샷에 있고 값 오류도 없음 (선언 0개인 서비스도 정상) |
| 누락 n | 서비스가 선언했지만 **최신 배포 스냅샷에 없는** 정책 키가 n개 → 콘솔에 등록할지 판단 |
| 기본값 n | 스냅샷에는 있으나 타입·범위 오류로 **코드 기본값으로 동작 중**인 키가 n개 (누락과 분리해 셈) |
| 알 수 없음 | 구 SDK이거나 보고 실패(`null`)라 정보가 없음. 살아 있는 인스턴스가 없는 클라이언트도 같습니다 |

누락은 "최신 **배포(스냅샷)** 기준"입니다. Draft에만 있고 아직 배포되지 않은 정책은 누락으로 계산됩니다. 사용 현황은 프로젝트 VIEWER 이상이 읽을 수 있습니다.

---

## 8. 후속 과제

관리 콘솔 표시(설정 경계 C안)는 완료되었습니다. 남은 과제는 [04. 로드맵](file:///Users/jes/workspace/daram-admin/docs/04-roadmap-and-next-steps.md)을 참고하세요.
