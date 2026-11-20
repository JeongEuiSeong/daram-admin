# Enterprise Backend Operations Platform

## 제품 요구사항 정의서 (PRD)

-   문서 버전: 1.0
-   작성 기준일: 2026-11-18
-   상태: 설계 기준안
-   제품 유형: 사내 다중 프로젝트용 Backend Integration & Operations
    Platform

------------------------------------------------------------------------

## 1. 제품 개요

### 1.1 목적

여러 Spring Boot 기반 서비스가 외부 사업자 API를 연동하고 운영하는 데
필요한 공통 기능을 중앙에서 관리하는 사내 플랫폼을 구축한다.

각 서비스는 Embedded SDK를 통해 외부 API를 직접 호출한다. 관리 플랫폼은
외부 시스템 연결 설정, API별 설정, 인증 참조, 장애 대응 정책, Feature
Flag, System Policy, 호출 모니터링, 승인 및 감사 기능을 제공한다.

핵심 목표는 프로젝트마다 반복 구현되는 연동·운영 코드를 줄이고, 설정
변경과 장애 대응을 표준화하며, 애플리케이션 재배포 없이 안전하게 운영
설정을 변경할 수 있게 하는 것이다.

### 1.2 제품 비전

-   여러 프로젝트의 외부 API 연동 설정을 하나의 관리 체계로 통합한다.
-   공통 설정과 프로젝트별·환경별 설정을 계층적으로 관리한다.
-   운영 설정을 Draft와 Publish로 분리하고, PROD 변경은 승인 후
    반영한다.
-   SDK가 마지막 정상 설정을 캐시하여 Management Plane 장애에도 서비스
    호출을 지속할 수 있도록 한다.
-   외부 API 호출의 성능, 실패, 상세 진단 정보를 중앙에서 관찰한다.
-   프로젝트별 네트워크 제약을 고려해 Test Agent를 통해 실제 실행 환경과
    가까운 API 테스트를 제공한다.

### 1.3 대상 사용자

  -----------------------------------------------------------------------
  사용자                              주요 책임
  ----------------------------------- -----------------------------------
  Platform Admin                      플랫폼 전역 설정, 프로젝트 등록,
                                      공통 정책 및 권한 관리

  Project Admin                       담당 프로젝트의 연동·정책·Feature
                                      Flag 관리

  Operator                            허용된 환경의 설정 변경, 테스트,
                                      모니터링 및 장애 분석

  Approver                            PROD 변경사항 검토 및 승인

  Viewer                              설정과 모니터링 정보의 읽기 전용
                                      조회

  Runtime SDK                         설정 동기화, 인증, API 호출, 정책
                                      평가, 이벤트 전송

  Test Agent                          관리자가 요청한 연결 및 API 테스트
                                      실행
  -----------------------------------------------------------------------

------------------------------------------------------------------------

## 2. 목표와 비목표

### 2.1 목표

1.  다중 프로젝트의 API 연동 설정을 중앙 관리한다.
2.  Global → Project → Environment 계층의 설정 상속을 제공한다.
3.  설정 변경의 검증, 승인, Publish, Rollback을 지원한다.
4.  Spring Boot Embedded SDK를 통해 공통 API 호출 기능을 제공한다.
5.  Feature Flag와 System Policy를 중앙 관리하고 런타임에서 평가한다.
6.  API 호출 통계와 개별 호출 이력을 제공한다.
7.  필요 시 Request/Response Body를 제한적으로 수집하고 안전하게
    조회한다.
8.  Admin API 테스트 콘솔과 별도 Test Agent를 제공한다.
9.  폐쇄망·분리망·Active-Active 환경에서 운영할 수 있도록 구성 요소를
    분리한다.

### 2.2 비목표 (MVP)

-   API 비즈니스 로직, 업무 DTO 및 서비스별 도메인 로직의 동적 생성
-   범용 ETL 또는 API Gateway 대체
-   Batch/Scheduler 작업 자체의 통합 실행·스케줄링
-   범용 워크플로 엔진 및 복잡한 정책 규칙 엔진
-   모든 외부 인증 방식의 최초 릴리스 동시 구현
-   운영자 입력만으로 임의 Java 코드를 실행하는 기능
-   SDK 없이 모든 외부 API 호출을 중앙 프록시로 중계하는 구조

------------------------------------------------------------------------

## 3. 핵심 설계 원칙

1.  **Embedded Runtime:** 실제 외부 API 호출은 각 서비스의 SDK가
    수행한다.
2.  **Control Plane / Runtime Plane 분리:** 관리·승인·설정 배포와 서비스
    실행 경로를 분리한다.
3.  **Immutable Snapshot:** Publish된 설정 버전은 불변으로 보관한다.
4.  **Fail-safe Configuration:** 신규 설정이 유효하지 않으면 기존 정상
    설정을 유지한다.
5.  **Environment Isolation:** Secret 및 운영 설정은 환경별로 분리한다.
6.  **Least Privilege:** 프로젝트·환경·기능별 최소 권한을 적용한다.
7.  **No Secret in Snapshot:** Secret 원문은 설정 Snapshot에 포함하지
    않고 참조만 저장한다.
8.  **Observable by Default:** 기본 통계와 호출 이력은 수집하되 상세
    Body 수집은 기본 비활성화한다.
9.  **Business Logic Stays in Code:** API 비즈니스 로직은 각
    애플리케이션에 유지한다.
10. **Extensible Providers:** 인증·Secret 저장소·전송 방식은 Provider
    인터페이스로 확장 가능하게 한다.

------------------------------------------------------------------------

## 4. 시스템 아키텍처

### 4.1 논리 아키텍처

``` text
                         Management Plane
+----------------------------------------------------------------+
| Admin Web                                                       |
|  - Project / Environment / API Integration                      |
|  - Feature Flag / System Policy                                  |
|  - Draft / Validation / Approval / Publish / Rollback            |
|  - Monitoring / API Test Console                                 |
+-------------------------------+--------------------------------+
                                |
                         Management API
                                |
+-------------------------------v--------------------------------+
| Configuration & Governance Services                             |
|  Project / Integration / Policy / Flag / RBAC / Audit            |
|  Snapshot / Validation / Approval / Publish / Rollback            |
+-------------------------------+--------------------------------+
                                |
                     PostgreSQL (HA / RDS)
                                |
                  Outbox / Event Notification
                                |
              +-----------------+------------------+
              |                                    |
       Runtime Sync API                      Test Agent API
              |                                    |
      +-------v---------+                  +-------v---------+
      | Embedded SDK    |                  | Test Agent      |
      | Spring Boot App |                  | Project/Network |
      |                 |                  | scoped          |
      | API Client      |                  |                 |
      | Auth Providers  |                  | Test Executor   |
      | Resilience      |                  | Connectivity    |
      | Flag / Policy   |                  | Diagnostics     |
      | Local Snapshot  |                  +-------+---------+
      +-------+---------+                          |
              |                                    |
              +----------------+-------------------+
                               |
                       External API Providers

Telemetry path:
Embedded SDK / Test Agent -> Telemetry Ingestion -> Metrics & Event Store
                                      |
                                Admin Monitoring
```

### 4.2 Plane 책임

#### Management Plane

-   프로젝트 및 환경 등록
-   외부 시스템·API 그룹·개별 API 설정 관리
-   Feature Flag 및 System Policy 관리
-   Secret Reference 관리
-   RBAC 및 승인 정책 적용
-   Draft 검증, Publish, Snapshot 버전 관리, Rollback
-   Runtime 설정 조회 및 이벤트 알림
-   API 모니터링 조회
-   Test Agent에 테스트 작업 전달

#### Runtime Plane

-   Spring Boot Embedded SDK
-   로컬 설정 Snapshot 캐시
-   설정 버전 동기화
-   외부 API 인증 및 호출
-   Retry, Circuit Breaker, Rate Limiter, Bulkhead
-   Feature Flag 및 System Policy 평가
-   호출 통계·이력 전송
-   선택적 상세 Request/Response 수집

#### Test Plane

-   프로젝트·환경에 등록된 Test Agent
-   관리 플랫폼에서 승인된 테스트 작업 수신
-   Agent가 위치한 네트워크에서 외부 API 연결 및 호출
-   결과와 제한된 진단 정보를 관리 플랫폼으로 반환
-   실제 서비스 트래픽과 테스트 트래픽 구분

### 4.3 고가용성

-   Management API는 Stateless 애플리케이션으로 구성하고 다중 인스턴스
    배포를 지원한다.
-   PostgreSQL은 운영 환경의 HA 구성 및 백업 정책을 적용한다.
-   Outbox 기반 이벤트 발행으로 DB Commit과 이벤트 발행 간 유실을
    방지한다.
-   Runtime SDK는 Management Plane에 대한 일시적 연결 실패 시 마지막
    정상 Snapshot을 사용한다.
-   SDK 인스턴스는 적용 중인 Snapshot 버전을 관리 플랫폼에 보고한다.
-   Test Agent는 작업 중복 수신에 안전하도록 Job ID 기반 멱등 처리를
    지원한다.

------------------------------------------------------------------------

## 5. 설정 관리 모델

### 5.1 계층 구조

설정 적용 우선순위는 다음과 같다.

`Environment > Project > Global`

-   Global: 모든 프로젝트의 기본값
-   Project: 특정 프로젝트의 공통 Override
-   Environment: DEV, QA, PROD 등 환경별 최종 Override

하위 계층에 값이 없으면 상위 값을 상속한다. 명시적으로 Override한 값을
삭제하면 상위 계층 값으로 복귀한다.

Admin은 최종 적용값과 설정 출처(Global / Project / Environment)를 함께
표시해야 한다.

### 5.2 환경

MVP 기본 환경은 다음과 같다.

-   DEV
-   QA
-   PROD

환경 이름과 추가 환경은 플랫폼 설정으로 확장 가능하게 설계한다. 단, 환경
식별자와 Secret 경계는 명확히 분리한다.

### 5.3 설정 변경 흐름

``` text
Draft
  |
  v
Static Validation
  |
  v
Validated
  |
  +---- DEV / QA ----> Publish ----> Active Snapshot
  |
  +---- PROD --------> Approval ----> Publish ----> Active Snapshot
```

-   Draft는 운영 Runtime에 영향을 주지 않는다.
-   Validation 실패 시 Publish할 수 없다.
-   DEV/QA는 승인 없이 Publish할 수 있다.
-   PROD는 승인 필수이며 작성자 본인의 승인을 금지한다.
-   Publish는 불변 Snapshot을 생성한다.
-   Rollback은 과거 Snapshot을 현재 버전으로 재배포하는 신규 Publish로
    처리한다.
-   모든 변경·승인·Publish·Rollback 행위는 감사 로그에 남긴다.

### 5.4 Snapshot 및 동기화

-   Snapshot은 프로젝트·환경별로 식별한다.
-   Snapshot에는 Secret 원문을 포함하지 않는다.
-   Publish 시 Outbox 이벤트를 기록한다.
-   Push는 Runtime에 변경 사실을 알리는 신호로 사용한다.
-   SDK는 관리 API에서 최신 Snapshot을 조회하고 검증한 뒤 원자적으로
    교체한다.
-   Polling은 Push 누락을 보정한다.
-   중복·역순 이벤트는 버전 비교로 안전하게 무시한다.
-   Snapshot 검증 실패 시 기존 정상 Snapshot을 유지한다.
-   SDK는 마지막 동기화 시각과 적용 버전을 보고한다.

------------------------------------------------------------------------

## 6. API Integration Management

### 6.1 관리 계층

API 연동은 다음 3단계로 관리한다.

1.  **External System**
    -   외부 사업자 식별자
    -   Base URL
    -   기본 인증 방식 및 Secret Reference
    -   공통 Header
    -   기본 Timeout / Retry
2.  **API Group**
    -   인증, 충전소, 세션 등 기능별 그룹
    -   그룹 공통 설정 및 Override
3.  **Individual API**
    -   API 식별자 및 설명
    -   HTTP Method / Path
    -   Path / Query Parameter 정의
    -   API별 Header
    -   Request Content Type
    -   Timeout / Retry / Resilience Override
    -   재시도 허용 여부 및 멱등성 설정

상위 설정을 하위 설정이 상속하며 하위 명시값이 우선한다.

### 6.2 API 설정 항목

-   Base URL 및 Path
-   HTTP Method
-   Path Parameter / Query Parameter
-   공통·개별 Header
-   Content-Type / Accept
-   인증 Provider 및 Secret Reference
-   Connection Timeout / Read Timeout
-   Retry 정책
-   Circuit Breaker 정책
-   Rate Limit / Bulkhead 정책
-   Idempotency Key 정책
-   API 활성화 여부
-   상세 모니터링 수집 수준

### 6.3 API 호출 방식

-   Spring RestClient 기반 공통 호출 클라이언트를 우선 제공한다.
-   서비스 비즈니스 DTO와 응답 매핑은 각 애플리케이션에서 담당한다.
-   SDK는 URL, 인증, 공통 Header, Timeout, Retry 등 운영 설정을
    적용한다.
-   동기 호출을 MVP 기본으로 한다.
-   비동기·Reactive 호출은 후속 확장으로 둔다.
-   API별 설정은 코드의 API 식별자와 연결하며, 운영자가 임의의 업무
    로직을 설정으로 작성하지 않는다.

------------------------------------------------------------------------

## 7. 인증 및 Secret 관리

### 7.1 인증 Provider

인증은 Provider 인터페이스로 분리한다.

지원 대상 인증 방식:

-   API Key (Header / Query)
-   Basic Authentication
-   Bearer Token
-   OAuth 2.0 Client Credentials
-   OAuth 2.0 Authorization Code
-   JWT 기반 인증
-   Mutual TLS (mTLS)
-   HMAC Signature
-   AWS Signature Version 4
-   Custom Provider 확장

### 7.2 구현 우선순위

MVP 우선순위:

1.  API Key
2.  Basic Authentication
3.  Bearer Token
4.  OAuth 2.0 Client Credentials
5.  mTLS

OAuth Authorization Code, JWT 서명 프로파일, HMAC, AWS Signature V4,
Custom Provider는 요구 사업자와 보안 검증에 따라 후속 릴리스로 확장한다.
Provider 인터페이스는 초기부터 확장 가능하게 정의한다.

### 7.3 Secret 저장 전략

Hybrid 방식을 채택한다.

-   외부 Secret Manager(Vault 등)를 우선 지원한다.
-   외부 Secret Manager를 사용할 수 없는 환경은 DB 암호화 저장을
    지원한다.
-   프로젝트·환경별 저장소 선택을 지원한다.
-   DB 저장 시 Envelope Encryption 등 검증된 암호화 방식을 사용하고
    암호화 키는 DB와 분리해 관리한다.
-   Secret 원문은 일반 설정 조회 API, 화면, 로그, Snapshot 및 감사
    이력에 포함하지 않는다.
-   Snapshot에는 Secret Reference만 포함한다.
-   SDK 또는 Agent는 자신에게 허용된 범위의 Secret만 조회한다.
-   Secret Rotation은 값 변경과 참조 유지가 가능하도록 설계한다.
-   Secret Manager 장애 시 자동으로 DB 저장소로 전환하지 않는다. 저장소
    간 동기화·최신성 문제가 발생할 수 있기 때문이다.

### 7.4 인증 토큰 관리

-   OAuth Token 발급·갱신·만료를 Provider가 담당한다.
-   Token Cache는 환경·인증 주체·Scope 등 적절한 키로 분리한다.
-   동시 갱신 요청은 Single-flight 방식으로 중복 발급을 줄인다.
-   갱신 실패는 모니터링 이벤트로 남기되 Token과 Secret은 마스킹한다.
-   토큰 만료 직전 갱신 여유 시간은 Provider 설정으로 관리한다.

------------------------------------------------------------------------

## 8. Resilience 및 장애 대응

### 8.1 지원 기능

-   Retry
-   Exponential Backoff
-   Circuit Breaker
-   Rate Limiter
-   Bulkhead
-   Fallback 인터페이스
-   Idempotency 지원
-   장애 상태 및 복구 모니터링
-   운영 중 정책 변경

Resilience4j를 우선 구현 기술로 사용한다.

### 8.2 Retry 정책

-   최대 재시도 횟수
-   초기 대기 시간 및 최대 대기 시간
-   Exponential Backoff 및 Jitter
-   재시도 대상 Status Code 및 예외 유형
-   API별 재시도 허용 여부
-   전체 호출 Deadline 고려

HTTP Method만으로 재시도 가능 여부를 단정하지 않는다. 요청의 실제
멱등성과 외부 사업자의 동작을 함께 고려한다.

### 8.3 Circuit Breaker

-   외부 시스템 또는 API 단위로 장애를 격리한다.
-   Closed / Open / Half-Open 상태를 관리한다.
-   실패율 및 최소 호출 수 기준을 설정한다.
-   Open 상태와 복구 탐색 결과를 모니터링한다.

### 8.4 Fallback 및 Idempotency

-   Fallback은 SDK가 제공하는 공통 인터페이스로 제공한다.
-   실제 대체 업무 로직은 서비스 애플리케이션이 구현한다.
-   Idempotency Key 생성·전달을 지원한다.
-   외부 사업자가 멱등성을 보장하지 않는 경우 SDK가 중복 실행을 완전히
    방지한다고 보장하지 않는다.
-   부작용이 있는 요청은 멱등성 보장 또는 명시적 재시도 허용 설정 없이는
    자동 재시도를 제한한다.

------------------------------------------------------------------------

## 9. Feature Flag

### 9.1 기능

-   기본 ON/OFF
-   DEV/QA/PROD 환경별 설정
-   사용자 ID 및 회원 유형 조건
-   사용자 그룹별 공개
-   비율 기반 Rollout (예: 10%, 30%, 50%)
-   점진적 Rollout 확대
-   긴급 중단

### 9.2 평가 방식

-   Feature Flag 평가는 Embedded SDK에서 수행한다.
-   사용자 식별자 기반 결정론적 Hash를 사용해 동일 사용자는 설정 변경이
    없는 한 동일 결과를 받는다.
-   조건 우선순위와 평가 순서를 명시적으로 정의한다.
-   관리 서버 장애 시 마지막 정상 설정을 사용한다.
-   사용자 식별 정보는 필요한 최소값만 평가에 사용하고 모니터링 로그에
    불필요하게 남기지 않는다.

------------------------------------------------------------------------

## 10. System Policy

### 10.1 데이터 타입

-   String
-   Number
-   Boolean
-   JSON

### 10.2 검증

-   필수 여부
-   기본값
-   최소·최대값
-   JSON 구조 검증
-   타입 검증
-   설정 간 종속성 검증

검증 실패 설정은 Publish를 차단한다.

### 10.3 정책 관리

-   Global → Project → Environment 상속
-   최종 적용값과 상속 출처 표시
-   변경 이력 및 Rollback
-   SDK의 타입 안전 조회 API 제공

복잡한 조건·시간대별 정책 규칙 엔진은 MVP에서 제외한다. 조건 기반 기능은
Feature Flag가 담당한다.

------------------------------------------------------------------------

## 11. API Monitoring 및 상세 추적

### 11.1 기본 수집

기본적으로 다음 정보를 수집한다.

-   호출 시각
-   프로젝트 / 환경
-   External System / API Group / API 식별자
-   HTTP Method / Endpoint 식별 정보
-   HTTP Status Code
-   응답시간
-   성공 / 실패 여부
-   오류 유형 및 제한된 오류 메시지
-   Correlation ID / Trace ID
-   호출 주체 및 테스트 여부

민감한 Query Parameter, Path 값, Header 값은 기본 마스킹한다.

### 11.2 통계 화면

-   총 호출 건수
-   성공 / 실패율
-   평균 응답시간
-   시간대별 호출 추이
-   Status Code 분포
-   API 및 외부 시스템별 성능
-   오류 유형별 추이
-   Circuit Breaker 상태
-   프로젝트·환경별 필터

### 11.3 개별 호출 이력

호출별 상세 화면에서 기본 메타데이터와 오류 진단 정보를 확인한다.
Correlation ID 및 Trace ID로 애플리케이션 로그와 연계할 수 있어야 한다.

### 11.4 선택적 상세 추적

상세 수집 모드:

-   OFF
-   ERROR_ONLY
-   ALL
-   SAMPLING

API별·환경별로 제어한다. 기본값은 OFF다.

상세 수집 대상:

-   Request Body
-   Response Body
-   허용된 Request / Response Header
-   상세 오류 정보

안전 정책:

-   민감정보 마스킹 규칙 적용
-   크기 제한 및 잘림 표시
-   별도 저장소 또는 분리된 테이블/스토리지 사용
-   암호화 저장 및 전송
-   상세 데이터 조회 권한 분리
-   조회 행위 감사 로그
-   운영 환경에서 ALL 사용 시 경고 및 승인 정책 적용 검토

### 11.5 보관 기간

  데이터                                  기본 보관 기간
  ------------------------------------- ----------------
  호출 통계 및 개별 호출 이력                       90일
  Request / Response Body 상세 데이터                7일

프로젝트·환경별 보관 기간 변경을 지원한다. 만료 데이터는 자동 삭제한다.
법적·보안상 별도 보존 요구가 있으면 조직 정책을 우선한다.

------------------------------------------------------------------------

## 12. API 사전 검증 및 테스트 콘솔

### 12.1 정적 검증

-   필수값 존재 여부
-   URL 및 HTTP Method 형식
-   인증 Provider 설정 유효성
-   Secret Reference 존재 및 접근 가능 여부(권한 범위 내)
-   타입 및 설정 간 종속성
-   Retry / Timeout 등 값 범위
-   상속 결과 및 최종 적용값

### 12.2 테스트 기능

-   외부 시스템 연결 테스트
-   DNS / TCP / TLS 연결 진단
-   인증 Token 발급 테스트
-   API별 테스트 호출
-   Header / Query / Path Parameter 입력
-   Request Body 구성
-   Response Status / Header / Body / 응답시간 확인
-   테스트 결과 이력 조회

### 12.3 테스트 실행 주체: 별도 Test Agent

Test Agent를 프로젝트 또는 네트워크 경계별로 배포한다.

-   Management Plane은 Agent에 Job을 전달한다.
-   Agent는 자신이 위치한 네트워크에서 외부 API를 호출한다.
-   Agent는 관리 플랫폼에 등록된 프로젝트·환경 범위에서만 동작한다.
-   Agent와 Management Plane 간 통신은 상호 인증 및 암호화를 적용한다.
-   Agent는 작업 ID, 설정 버전, 실행자, 대상 API를 검증한다.
-   Agent는 결과를 반환하고 민감정보를 마스킹한다.
-   Agent는 실제 Runtime SDK와 가능한 한 동일한 인증·Timeout·Retry
    설정을 사용한다.
-   테스트 실행 모드에서는 운영 트래픽과 식별자를 분리한다.

### 12.4 안전 정책

-   PROD 테스트는 별도 권한이 필요하다.
-   POST / PUT / PATCH / DELETE 등 데이터 변경 가능 API는 실행 전 경고와
    명시적 확인을 요구한다.
-   테스트 API의 부작용 가능성을 운영자가 확인하도록 한다.
-   테스트 호출은 Monitoring에서 실제 서비스 호출과 구분한다.
-   상세 Body 보관은 기존 상세 추적 정책과 동일한 보호·보관 규칙을
    적용한다.
-   Agent는 임의 명령 실행이나 범용 프록시 기능을 제공하지 않는다.

------------------------------------------------------------------------

## 13. RBAC 및 감사

### 13.1 역할

-   PLATFORM_ADMIN
-   PROJECT_ADMIN
-   OPERATOR
-   APPROVER
-   VIEWER

### 13.2 권한 범위

-   사용자에게 여러 프로젝트의 역할을 부여할 수 있다.
-   역할은 프로젝트 및 환경 범위로 제한할 수 있다.
-   PROD 승인 권한은 별도로 부여한다.
-   PROD 승인자는 본인이 작성한 변경사항을 승인할 수 없다.
-   상세 Body 조회 및 PROD 테스트 권한은 일반 조회 권한과 분리한다.
-   권한 변경 이력을 감사 로그에 남긴다.

### 13.3 감사 로그

다음 행위를 기록한다.

-   로그인 및 권한 변경
-   프로젝트·환경 생성 및 변경
-   API 연동 설정 변경
-   Secret Reference 변경 및 Secret 관리 작업의 메타데이터
-   Draft / Validation / Approval / Publish / Rollback
-   Feature Flag / System Policy 변경
-   상세 Body 조회
-   PROD 테스트 실행
-   Test Agent 등록·해제 및 설정 변경

Secret 원문, 인증 토큰, 민감 Request/Response Body는 감사 로그에
기록하지 않는다.

------------------------------------------------------------------------

## 14. SDK 설계

### 14.1 제공 형태

-   Maven 의존성으로 제공
-   Spring Boot Starter 제공
-   사내 Maven Repository / Nexus 배포 지원
-   SDK 버전과 Management Plane API 버전 호환성 정책 제공

### 14.2 주요 모듈

  모듈                       책임
  -------------------------- ----------------------------
  Configuration Client       Snapshot 조회 및 동기화
  Local Snapshot Store       마지막 정상 설정 캐시
  Partner API Client         공통 외부 API 호출
  Authentication Providers   인증 처리
  Resilience Module          Retry / Circuit Breaker 등
  Feature Flag Client        Flag 평가
  System Policy Client       타입 안전 정책 조회
  Telemetry Client           호출 이력 및 통계 전송
  Secret Resolver            Secret Reference 해석

### 14.3 런타임 동작

-   애플리케이션 시작 시 Snapshot 로딩을 시도한다.
-   관리 서버 연결이 실패해도 로컬에 유효한 Snapshot이 있으면 기동 및
    호출을 허용한다.
-   최초 기동이며 유효한 Snapshot이 전혀 없는 경우 필수 설정에 따라 기동
    실패 또는 해당 연동 비활성화를 선택할 수 있도록 한다.
-   신규 Snapshot은 검증 후 원자적으로 교체한다.
-   동기화 실패 시 기존 Snapshot을 유지한다.
-   SDK는 현재 적용 버전과 동기화 상태를 보고한다.
-   Telemetry 전송 실패가 업무 API 호출을 지연시키거나 실패시키지 않도록
    비동기·버퍼링 구조를 사용한다.

### 14.4 버전 및 호환성

-   Management API와 SDK의 호환 가능한 버전 범위를 명시한다.
-   Snapshot Schema Version을 포함한다.
-   하위 호환이 불가능한 설정 스키마 변경은 버전 마이그레이션 절차를
    거친다.
-   SDK 업데이트는 애플리케이션 빌드·배포가 필요하며, 운영 설정 변경은
    재배포 없이 반영한다.

------------------------------------------------------------------------

## 15. Admin UI 주요 메뉴

1.  Dashboard
2.  Projects
3.  Environments
4.  External Systems
5.  API Groups
6.  APIs
7.  Feature Flags
8.  System Policies
9.  Secrets & Secret References
10. Drafts & Validation
11. Approvals
12. Published Snapshots
13. Runtime Instances
14. API Monitoring
15. API Test Console
16. Test Agents
17. Users & Roles
18. Audit Logs
19. Platform Settings

------------------------------------------------------------------------

## 16. 데이터 모델 초안

주요 도메인 엔티티는 다음과 같다.

  엔티티                  주요 목적
  ----------------------- ----------------------------------------
  Project                 관리 대상 애플리케이션 프로젝트
  Environment             DEV / QA / PROD 등 환경
  RuntimeInstance         SDK가 탑재된 실행 인스턴스
  ExternalSystem          외부 사업자 시스템
  ApiGroup                기능별 API 그룹
  ApiDefinition           개별 API 정의
  ConfigurationDraft      수정 중인 설정
  ConfigurationSnapshot   Publish된 불변 설정
  SnapshotVersion         프로젝트·환경별 버전
  OutboxEvent             동기화 이벤트 발행 보장
  SecretReference         외부 Secret 또는 암호화 DB Secret 참조
  FeatureFlag             Feature Flag 정의 및 규칙
  SystemPolicy            타입이 지정된 정책 정의
  Approval                PROD 승인 정보
  AuditLog                관리 행위 감사 기록
  ApiCallRecord           개별 호출 이력
  ApiCallAggregate        호출 통계
  ApiCallPayload          선택적 Request/Response 상세 데이터
  TestAgent               등록된 테스트 Agent
  TestJob                 Agent 실행 작업
  TestResult              테스트 결과

구체적인 컬럼, 인덱스, 파티셔닝 및 저장소 선택은 상세 설계 단계에서
확정한다. 대용량 호출 이력과 Body 데이터는 설정·승인 트랜잭션 테이블과
저장·수명주기를 분리한다.

------------------------------------------------------------------------

## 17. 비기능 요구사항

### 17.1 가용성 및 장애 격리

-   Management Plane 장애가 이미 실행 중인 서비스의 외부 API 호출을 직접
    중단시키지 않아야 한다.
-   SDK는 마지막 정상 Snapshot으로 동작해야 한다.
-   설정 동기화와 Telemetry 전송은 업무 API 호출 경로와 격리한다.
-   외부 사업자별 Resilience 상태를 분리한다.
-   Management Plane은 다중 인스턴스 구성을 지원한다.

### 17.2 성능

-   Feature Flag 및 System Policy 평가는 로컬 메모리 설정을 사용해
    네트워크 왕복 없이 수행한다.
-   API 호출에 추가되는 SDK 오버헤드는 최소화한다.
-   Telemetry는 비동기 전송을 기본으로 한다.
-   Snapshot은 변경 시에만 다운로드한다.
-   대용량 Body 수집은 크기 제한 및 Sampling을 적용한다.

정량적인 TPS, 지연시간, 동시 사용자 및 데이터량 목표는 부하 테스트와
실제 운영 규모 조사 후 확정한다.

### 17.3 보안

-   관리 UI 및 API 인증 연계
-   RBAC 및 환경별 권한
-   TLS 통신
-   Secret 암호화 및 키 분리
-   로그 및 모니터링 민감정보 마스킹
-   PROD 승인 및 자기 승인 금지
-   상세 Body 조회 감사
-   Test Agent 상호 인증
-   최소 권한 기반 Runtime·Agent 인증

### 17.4 운영성

-   Health / Readiness Check
-   구조화 로그
-   Correlation ID / Trace ID
-   Prometheus 호환 Metrics
-   OpenTelemetry 연계 고려
-   설정 버전·동기화 상태 조회
-   자동 백업 및 복구 절차
-   DB Migration 관리
-   폐쇄망 설치를 위한 의존성 및 이미지 사전 반입 절차

------------------------------------------------------------------------

## 18. 기술 구성 권고안

  영역                    권고 기술
  ----------------------- -----------------------------------------
  Backend                 Java / Spring Boot
  Build                   Maven Multi-module
  Database                PostgreSQL
  API Client              Spring RestClient
  Resilience              Resilience4j
  Runtime Configuration   Embedded SDK + Local Cache
  Event Reliability       Transactional Outbox + Polling
  Secret                  Vault Provider + DB Encryption Provider
  Metrics                 Micrometer / Prometheus
  Tracing                 OpenTelemetry 연계
  Admin Frontend          조직 표준 웹 프레임워크
  Deployment              사내 표준 컨테이너 또는 EC2 배포 방식
  Repository              사내 Nexus 및 Git 저장소

기술 버전은 실제 개발 착수 시 사내 표준과 보안 승인 버전을 기준으로
고정한다. 특정 Spring Boot 메이저 버전 업그레이드를 제품 요구사항으로
강제하지 않는다.

------------------------------------------------------------------------

## 19. MVP 범위 및 단계별 로드맵

### Phase 1 --- Platform Foundation

-   Project / Environment 관리
-   Global → Project → Environment 설정 상속
-   External System / API Group / API 관리
-   API Key / Basic / Bearer / OAuth Client Credentials 인증
-   Secret Reference 및 Vault / DB 암호화 Provider
-   Draft / Validation / Publish / Snapshot / Rollback
-   DEV / QA 즉시 Publish, PROD 승인
-   RBAC 및 감사 로그
-   Embedded SDK 기본 기능
-   Polling 기반 동기화와 Outbox 이벤트 구조

### Phase 2 --- Runtime Resilience & Governance

-   Push + Polling Hybrid 동기화
-   Retry / Circuit Breaker / Rate Limiter / Bulkhead
-   Idempotency 지원
-   Feature Flag
-   System Policy
-   Runtime Instance 및 적용 버전 관리
-   기본 API Monitoring 통계 및 개별 호출 이력

### Phase 3 --- Test & Advanced Observability

-   Test Agent
-   API Test Console
-   DNS / TCP / TLS 연결 진단
-   인증 및 API 테스트
-   선택적 Request / Response Body 추적
-   상세 조회 권한 및 감사
-   90일 / 7일 자동 보관·삭제 정책
-   Sampling 및 오류 중심 상세 추적

### 후속 확장

-   OAuth Authorization Code
-   JWT / HMAC / AWS Signature V4 Provider
-   Batch / Scheduler 관리
-   API Template
-   고급 정책 엔진(실제 요구가 확인되는 경우)
-   Reactive API Client
-   고급 비용·쿼터 분석 및 외부 사업자별 SLA 분석

------------------------------------------------------------------------

## 20. 주요 사용자 시나리오

### 20.1 외부 API 신규 등록

1.  Project Admin이 External System을 등록한다.
2.  Base URL과 공통 인증 Provider를 설정한다.
3.  Secret Reference를 연결한다.
4.  API Group을 생성한다.
5.  개별 API의 Method, Path, Parameter 및 Override 설정을 등록한다.
6.  정적 검증을 실행한다.
7.  Test Agent를 통해 연결 및 API 테스트를 수행한다.
8.  DEV에 Publish하고 SDK 적용 버전을 확인한다.
9.  QA 검증 후 PROD Draft를 생성한다.
10. Approver가 Diff를 검토하고 승인한다.
11. PROD Publish 후 Runtime 적용 상태를 모니터링한다.

### 20.2 운영 설정 변경

1.  Operator가 기존 설정에서 Draft를 생성한다.
2.  Timeout 또는 Retry 값을 수정한다.
3.  정적 검증을 실행한다.
4.  영향받는 프로젝트·환경·API를 확인한다.
5.  DEV/QA는 Publish한다.
6.  PROD는 승인 후 Publish한다.
7.  SDK가 새 Snapshot을 받아 원자적으로 교체한다.
8.  적용 버전과 호출 지표를 확인한다.

### 20.3 외부 API 장애 분석

1.  Dashboard에서 실패율 또는 응답시간 증가를 확인한다.
2.  외부 시스템 및 API별로 필터링한다.
3.  개별 호출 이력에서 Status, 오류 유형, Trace ID를 확인한다.
4.  필요한 권한이 있으면 상세 Body를 조회한다.
5.  Circuit Breaker 및 Retry 상태를 확인한다.
6.  설정 조정 또는 Rollback 후 회복 여부를 확인한다.

------------------------------------------------------------------------

## 21. MVP 수용 기준

### 설정 및 배포

-   Global / Project / Environment 우선순위가 정확히 적용된다.
-   하위 Override 삭제 시 상위 값으로 복귀한다.
-   Publish Snapshot은 불변이다.
-   DEV/QA는 승인 없이 Publish할 수 있다.
-   PROD는 승인 없이 Publish할 수 없다.
-   작성자 본인의 PROD 승인은 차단된다.
-   Rollback은 이전 정상 설정을 새 Snapshot으로 재적용한다.
-   유효하지 않은 Snapshot은 Runtime에 적용되지 않는다.

### Runtime SDK

-   SDK가 시작 시 Snapshot을 로드한다.
-   Management Plane 장애 시 마지막 정상 Snapshot으로 동작한다.
-   Push 이벤트 중복·누락 상황에서도 Polling으로 최종 버전에 수렴한다.
-   설정 갱신 실패가 현재 정상 호출을 중단시키지 않는다.
-   Feature Flag와 System Policy는 로컬 평가된다.

### API 호출

-   공통 설정과 API별 Override가 정확히 병합된다.
-   인증 Provider가 API별 설정에 맞게 동작한다.
-   Timeout 및 Resilience 정책이 적용된다.
-   멱등성이 확인되지 않은 부작용 요청은 무조건 재시도하지 않는다.

### 모니터링 및 보안

-   기본 호출 이력과 통계가 기록된다.
-   상세 Body 수집은 기본 비활성화다.
-   Secret 및 민감정보가 로그와 UI에 노출되지 않는다.
-   보관 기간이 지난 데이터는 자동 삭제된다.
-   상세 Body 조회 및 PROD 테스트는 권한과 감사 로그가 적용된다.

### Test Agent

-   Agent는 등록된 프로젝트·환경 범위에서만 작업한다.
-   작업 ID 중복 수신 시 중복 실행을 방지한다.
-   테스트 결과가 관리 플랫폼에 기록된다.
-   PROD 데이터 변경 가능 API는 별도 확인 절차를 거친다.
-   Agent가 임의 명령 실행 수단으로 사용될 수 없어야 한다.

------------------------------------------------------------------------

## 22. 주요 위험 및 대응

  -----------------------------------------------------------------------
  위험                                대응
  ----------------------------------- -----------------------------------
  Management Plane 장애               SDK Local Snapshot 및 Polling
                                      재시도

  잘못된 설정 Publish                 정적 검증, 승인, 불변 Snapshot,
                                      Rollback

  Secret 유출                         Secret Reference, 암호화, 마스킹,
                                      최소 권한

  대량 Telemetry로 인한 부하          비동기 전송, Sampling, 보관 기간,
                                      저장소 분리

  Body 데이터 민감정보 유출           기본 OFF, 마스킹, 암호화, 조회 감사

  외부 API 중복 요청                  멱등성 정책 및 재시도 제한

  Test Agent 악용                     상호 인증, 작업 서명/검증, 범위
                                      제한, 명령 실행 금지

  SDK 버전 파편화                     호환성 매트릭스 및 Snapshot Schema
                                      Version

  공통 설정 변경의 광범위한 영향      Publish 전 영향 범위 표시 및 승인

  Secret Manager 장애                 자동 저장소 Failover 금지,
                                      캐시·복구 정책 별도 설계
  -----------------------------------------------------------------------

------------------------------------------------------------------------

## 23. 가정 및 후속 상세 설계 항목

다음 항목은 PRD 방향을 확정한 뒤 상세 설계 또는 구현 착수 전에
구체화한다.

1.  정량적 성능 목표(TPS, P95/P99 지연, 동시 Runtime 수)
2.  호출 이력 저장소 및 파티셔닝 전략
3.  Body 저장소의 구체적인 기술과 암호화 키 관리 방식
4.  사용자 인증(사내 SSO/OIDC 등) 연계 방식
5.  Test Agent 설치·업데이트·인증서 발급 및 폐기 절차
6.  Push 이벤트 전달 기술과 방화벽 정책
7.  SDK 최초 기동 시 Snapshot이 없는 경우의 프로젝트별 동작 정책
8.  API별 상세 추적 최대 Body 크기 및 Sampling 비율
9.  API 테스트 작업의 최대 실행 시간·동시성·쿼터
10. Secret Rotation 시 SDK 캐시 무효화 및 갱신 전파 방식
11. DEV/QA/PROD 외 추가 환경의 권한·승인 정책
12. 백업·복구 목표(RPO/RTO) 및 재해복구 구성
13. 운영자 화면의 검색·필터·내보내기 정책
14. OpenTelemetry 및 기존 사내 관측 플랫폼 연계 방식

이 항목들은 제품 방향을 바꾸는 미결정 사항이라기보다, 운영 규모와 사내
표준을 확인한 후 확정할 상세 설계 항목이다.

------------------------------------------------------------------------

## 24. 통합 Decision Log

  ID      의사결정 영역          확정안
  ------- ---------------------- -------------------------------------------------
  D-001   Runtime 아키텍처       A --- Embedded SDK
  D-002   사용 범위              MULTI --- 다중 프로젝트
  D-003   MVP 기능 범위          B --- API 연동 + 운영 관리
  D-004   Runtime 설정 동기화    C --- Hybrid Push + Polling
  D-005   설정 관리 단위         B --- Global 공통 + Project별
  D-006   환경 관리              B --- Global → Project → Environment
  D-007   승인 및 배포           C --- DEV/QA 즉시, PROD 승인
  D-008   사용자 권한            B --- 프로젝트 및 환경별 RBAC
  D-009   API Monitoring         B --- 통계 + 개별 호출 이력
  D-010   모니터링 보관          통계/호출 이력 90일, Body 7일
  D-011   Feature Flag           C --- 조건 기반 + 점진적 Rollout
  D-012   System Policy          B --- 타입 및 검증 규칙
  D-013   Secret 관리            C --- 외부 Secret Manager 우선 + DB 암호화 저장
  D-014   API 연동 관리 단위     B --- External System + API Group + API
  D-015   인증 방식              C --- 주요·고급 인증 및 Provider 확장 구조
  D-016   장애 대응              C --- Resilience + Fallback + Idempotency
  D-017   사전 검증 및 테스트    C --- API Test Console
  D-018   API 테스트 실행 주체   C --- 별도 Test Agent

------------------------------------------------------------------------

## 25. 최종 제품 방향

본 제품은 단순한 API 설정 관리 도구가 아니라, 다중 Spring Boot 서비스의
외부 연동과 운영 정책을 통합 관리하는 사내 플랫폼으로 정의한다.

MVP는 API Integration Management, Embedded SDK, 설정 Snapshot·승인·배포,
Secret 관리, Feature Flag, System Policy, Resilience 및 기본
Monitoring을 중심으로 구축한다. API Test Agent와 상세 Body 추적은
보안·네트워크 검증을 포함한 단계적 도입 대상으로 둔다.

제품의 가장 중요한 성공 기준은 중앙 관리 기능의 수가 아니라, 실제
Runtime의 안정성을 해치지 않으면서 운영 변경을 안전하고 빠르게 반영하고
장애 원인을 추적할 수 있는지 여부다.
