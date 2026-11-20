# Daram Platform: 엔터프라이즈 백엔드 프레임워크 & 금융권 수준 관리 플랫폼

> **"단순한 관리자(Admin) 도구를 넘어, 대규모 분산 환경에서 발생하는 데이터 불일치, 네트워크 장애, 중복 결제 및 금융 보안 규제를 해결하는 올인원 엔터프라이즈 백엔드 프레임워크 & 거버넌스 플랫폼"**

---

## 1. 프로젝트 개요 (Executive Summary)

현대의 마이크로서비스 아키텍처(MSA) 및 금융·엔터프라이즈 환경에서는 서비스 간 네트워크 단절, 분산 트랜잭션 실패, 동시 요청에 의한 중복 결제, 엄격한 금융 보안 가이드라인(ISMS-P, 전자금융감독규정) 준수 등 고난도의 기술적 과제가 빈번하게 발생합니다.

**Daram Platform**은 각 비즈니스 서비스 개발팀이 복잡한 분산 시스템 공통 기술(멱등성, 아웃박스, 사가 오케스트레이션, 서킷 브레이커, 동적 설정 동기화)을 매번 중복 구현하지 않고, Spring Boot SDK 스타터(`daram-sdk-spring-boot-starter`) 의존성 하나만으로 손쉽게 엔터프라이즈급 안정성을 확보할 수 있도록 설계된 **백엔드 공통 프레임워크 겸 중앙 통합 관제 플랫폼**입니다.

```mermaid
flowchart TB
    subgraph ClientLayer ["Client & Management Plane"]
        AdminUI["Admin Web Console (React / Vite)"]
        MgmtAPI["Daram Management API (:8080)<br/>- RBAC & Audit Log<br/>- 2FA OTP & Financial Security<br/>- Configuration / Policy Sync"]
        H2DB[(File-based H2 Database<br/>daramdb.mv.db)]
    end

    subgraph ServiceLayer ["Business Services with Daram SDK (:8081)"]
        Receiver["Business Service (e.g. sample-receiver-service)"]
        subgraph SDK ["Daram SDK Spring Boot Starter"]
            IdempAspect["@Idempotent Guard<br/>(SpEL / Header Lock / Cache Hit)"]
            SagaEng["SagaCoordinator<br/>(Action & LIFO Compensate Engine)"]
            OutboxPub["Transactional Outbox<br/>(JdbcOutboxStore / Relay Scheduler)"]
            ResilExec["Resilience Executor<br/>(CircuitBreaker / Retry / Bulkhead)"]
            SyncClient["ConfigSyncClient<br/>(Local Snapshot Fallback)"]
        end
    end

    subgraph InfraLayer ["Infrastructure & External"]
        KafkaBroker[["Kafka Broker / Topic"]]
        ExternalPG["External Services (PG Gateway / Legacy)"]
    end

    AdminUI -->|HTTP Session Cookie| MgmtAPI
    MgmtAPI --> H2DB
    Receiver --> SDK
    SyncClient -.->|Polling Sync| MgmtAPI
    OutboxPub -->|At-least-once| KafkaBroker
    SagaEng -->|LIFO Rollback on Fault| ExternalPG
    IdempAspect -.->|In-Progress 409 / Completed 200| Receiver
```

---

## 2. 전체 기능 목록 및 상세 명세 (Feature Catalog)

| 영역 | 기능명 | 주요 적용 기술 | 존재 이유 (Why / 해결한 문제) |
| :--- | :--- | :--- | :--- |
| **분산 거버넌스** | **분산 멱등성 가드 (`@Idempotent`)** | Spring AOP, SpEL, ConcurrentHashMap / Redis, Jackson | 네트워크 지연이나 사용자의 중복 클릭으로 인한 이중 결제/중복 주문 사고를 방지하고, 기처리된 요청은 연산 없이 캐시된 결과를 즉시 반환 |
| **분산 거버넌스** | **트랜잭셔널 아웃박스 (`DaramOutboxPublisher`)** | Spring Tx, JdbcTemplate, RDB ACID Transaction, Apache Kafka | DB 저장과 메시지 브로커 발행 간 2PC 없이 원자적 일관성을 보장하고, 롤백 시 유령 메시지 발행 원천 차단 및 장애 시 자동 복구 |
| **분산 거버넌스** | **분산 Saga 오케스트레이터 (`SagaCoordinator`)** | Fluent Builder DSL, LIFO Compensation, State Machine | 다단계 분산 서비스 호출(재고 $\rightarrow$ 포인트 $\rightarrow$ PG 결제) 중 중간 단계 장애 발생 시 이전 단계들을 역순으로 자동 롤백/보상 |
| **금융권 보안** | **Google OTP 2차 인증 (2FA TOTP)** | RFC 6238 TOTP, HmacSHA1, Base32 | 금융 보안 규정에 따른 관리자 콘솔 2팩터 필수 인증 구현 |
| **금융권 보안** | **비밀번호 5회 오류 계정 잠금** | BCrypt, Spring Data JDBC/JPA, Transaction Isolation | 무차별 대입(Brute-Force) 공격 차단 및 최고관리자(`SUPER_ADMIN`) 해제 거버넌스 |
| **금융권 보안** | **90일 미접속 휴면 계정 자동 전환** | Instant/ChronoUnit, Scheduled Audit Batch | 방치된 관리자 계정을 탈취하여 악용하는 보안 위협 차단 |
| **금융권 보안** | **안전한 세션 쿠키 & 중복 로그인 방어** | HttpOnly, SameSite=Strict, Secure, ConcurrentSessionMap | XSS를 통한 세션 탈취 방지, 15분 유휴 타임아웃, 다중 기기 중복 로그인 감지 및 이전 세션 강제 만료 |
| **보안 & 인가** | **메뉴 & 백엔드 API RBAC 이중 차단** | HandlerInterceptor, PatternMatcher, Spring Web | 권한 없는 화면의 UI 진입 차단뿐만 아니라, DevTools/cURL 등을 통한 직접적인 백엔드 REST API 호출까지 403 Forbidden 차단 |
| **감사 로그** | **화면 접근 & 데이터 변경 Diff 감사로그** | AOP / Interceptor, JSON Diff, Async Logging | 침해 사고 또는 데이터 위변조 발생 시 추적을 위한 화면 접근 이력 및 변경 전/후 상세 데이터 추적성(Traceability) 확보 |
| **회복 탄력성** | **적응형 서킷 브레이커 & 재시도** | Resilience4j (CircuitBreaker, Retry, Bulkhead) | 외부 연동 서비스(PG, 알림 등) 장애 시 시스템 전체로 장애가 전파되는 연쇄 폭포(Cascading Failure) 현상 차단 |
| **형상 관리** | **피처 플래그 & 런타임 정책 동기화** | Polling Client, Local Snapshot Store, Fallback Cache | 무중단 릴리즈, 카나리 배포, 긴급 Kill-Switch 기능 및 관리 서버 장애 시에도 로컬 디스크 스냅샷으로 영구 가용성 확보 |

---

## 3. 핵심 기능별 심층 분석 (Deep Dive)

### 3.1. 분산 트랜잭션 & 멱등성 거버넌스

#### 1) 분산 멱등성 가드 애노테이션 (`@Idempotent`)
- **존재 이유:**
  - 모바일 앱이나 웹 프론트엔드에서 결제 버튼을 연타하거나, 네트워크 타임아웃으로 HTTP 클라이언트가 동일 요청을 재시도할 때 발생하는 **"중복 결제"**는 금융 및 전자상거래 서비스의 치명적인 사고입니다.
- **설계 및 해결 방식:**
  - SpEL(Spring Expression Language)을 통해 요청 바디의 특정 필드(`key = "#request.orderId"`) 또는 HTTP 헤더(`headerName = "X-Idempotency-Key"`)에서 멱등키를 유연하게 추출.
  - **In-Progress 충돌 방어:** 동일 키로 요청이 처리 중인 동안 재인입 시 `409 Conflict` (`IdempotencyConflictException`)를 반환하여 동시성 경합 방어.
  - **Completed 응답 복원:** 이미 성공한 요청은 비즈니스 로직(DB 연산, 외부 결제)을 건너뛰고, 이전 저장된 `ResponseEntity` 상태코드와 바디를 그대로 역직렬화하여 `200 OK`로 즉시 반환.
  - **Fail-Safe 락 해제:** `releaseOnFailure = true` 설정을 통해 비즈니스 예외 발생 시 키를 자동 해제하여 정상적인 재시도를 허용.

#### 2) 트랜잭셔널 아웃박스 패턴 (`JdbcOutboxStore` / `KafkaOutboxMessageDispatcher`)
- **존재 이유:**
  - 비즈니스 DB에 주문을 저장한 후 카프카로 메시지를 발행할 때, "DB 커밋은 성공했으나 카프카 전송 실패" 또는 "카프카 전송은 성공했으나 DB 트랜잭션이 롤백되어 존재하지 않는 주문의 메시지가 발행되는 유령 이벤트(Ghost Event)" 불일치 문제가 발생합니다.
- **설계 및 해결 방식:**
  - **동일 DB 트랜잭션 원자적 저장:** 비즈니스 엔티티가 INSERT되는 동일 물리 DB Connection에서 `daram_outbox_events` 테이블에 PENDING 상태로 원자적 저장 (`JdbcTemplate`).
  - **트랜잭션 커밋 직후 디스패치:** `TransactionSynchronizationManager.afterCommit()` 훅을 사용하여 DB 커밋이 100% 완료된 시점에만 비동기로 카프카 메시지 디스패치.
  - **지수 백오프 자동 복구 스케줄러 (`OutboxRelayScheduler`):** 네트워크 일시 장애로 발행되지 못한 이벤트를 백그라운드에서 주기적으로 탐색하여 재발행 (최소 1회 전송 보장: At-least-once Delivery).
  - **엔터프라이즈 컨슈머 메타데이터:** 카프카 레코드 헤더에 `X-Event-Id`, `X-Event-Type`, `X-Aggregate-Type`을 주입하여 수신 서비스에서 멱등적 컨슈밍을 할 수 있도록 지원.

#### 3) 분산 Saga 보상 트랜잭션 오케스트레이터 (`SagaCoordinator`)
- **존재 이유:**
  - MSA 환경에서는 서로 다른 데이터베이스를 사용하는 여러 서비스(재고 서비스, 포인트 서비스, 외부 PG사) 간에 전통적인 2-Phase Commit(2PC) 분산 트랜잭션을 적용하기 어렵습니다.
- **설계 및 해결 방식:**
  - **직관적인 Fluent Builder DSL 제공:** 개발자가 정방향 액션(`action`)과 역방향 롤백(`compensate`)을 체이닝 형태로 한눈에 파악할 수 있도록 설계.
  - **LIFO (Last-In-First-Out) 역순 보상:** 다단계 실행 도중 예외가 발생하면, 앞서 이미 성공적으로 실행 완료된 Step들을 정확히 **역순**으로 순회하며 보상 로직을 자동 실행.
  - **상태 추적 및 영속화:** `PENDING` $\rightarrow$ `RUNNING` $\rightarrow$ `COMPLETED` 또는 장애 시 `COMPENSATING` $\rightarrow$ `COMPENSATED` / `COMPENSATION_FAILED` 상태를 기록하여 감사 추적성 보장.

---

### 3.2. 금융권 수준의 보안 및 인증/인가 거버넌스

#### 1) 2FA Google OTP (RFC 6238 TOTP)
- **존재 이유:**
  - 전자금융감독규정 및 ISMS-P 기준에 따라 관리자 시스템은 ID/비밀번호 단일 인증이 금지되며, 반드시 소유 기반의 추가 인증(2-Factor Authentication)이 필수적입니다.
- **설계 및 해결 방식:**
  - RFC 6238 시간 기반 일회용 패스워드(TOTP) 알고리즘 직접 구현 (HmacSHA1, Base32 Secret Key).
  - 30초 단위 타임스텝 검증 및 모바일 기기와 서버 간 시간 오차(±1 슬롯) 보정 로직 적용.

#### 2) 계정 잠금 및 휴면 계정 거버넌스
- **존재 이유:** 무차별 비밀번호 대입 공격 방어 및 미사용 퇴사자/방치 계정을 통한 내부 침해 방지.
- **설계 및 해결 방식:**
  - **5회 연속 실패 시 잠금:** 비밀번호 또는 OTP 5회 실패 시 계정을 즉시 `LOCKED`로 격리. (실패 카운트 변경이 트랜잭션 롤백에 취소되지 않도록 트랜잭션 격리 분리).
  - **90일 미접속 휴면 전환:** 마지막 로그인 일시로부터 90일 경과 시 계정을 `DORMANT`로 변경하여 로그인 차단.
  - **최고관리자 원클릭 해제:** `SUPER_ADMIN` 권한자만 감사 로그를 남기며 계정을 잠금 해제(Unlock) 가능.

#### 3) 세션 쿠키 보안 & 동시 로그인 차단
- **존재 이유:** JWT(Local Storage) 탈취로 인한 영구 세션 하이재킹 위험 방지 및 보안 감사 준수.
- **설계 및 해결 방식:**
  - 세션 쿠키(`DARAM_SESSION_ID`)에 `HttpOnly`, `SameSite=Strict`, `Path=/` 적용하여 브라우저 JS(XSS) 접근 원천 차단.
  - 15분 동안 활동이 없으면 자동 만료되는 유휴 타임아웃(Idle Timeout) 적용.
  - 중복 로그인 시 기존에 접속해 있던 구 세션을 즉시 무효화(`ConcurrentHashMap` 기반 인메모리 세션 스토어).

#### 4) 메뉴 & API 이중 차단 RBAC 및 데이터 Diff 감사 로그
- **존재 이유:** 프론트엔드 버튼 숨김만으로는 Postman/cURL을 통한 직접 API 호출을 막을 수 없으며, 금융 감사 시 "누가, 언제, 어떤 데이터를 어떻게 바꿨는지" 증빙해야 합니다.
- **설계 및 해결 방식:**
  - `RbacAccessInterceptor`를 통해 URL 패턴 매칭을 수행하여 권한 없는 API 호출 시 백엔드 단에서 `403 Forbidden` 강제 차단.
  - 화면 진입 시 `page_access_logs`에 IP, User-Agent, 사용자 정보를 기록.
  - 데이터 변경 행위 시 `audit_logs`에 변경 전/후 JSON Diff를 기록하여 데이터 무결성 보장.

---

## 4. 기술 스택 & 아키텍처 의사결정 (Tech Stack & ADR)

| 구분 | 기술 스택 | 선정 이유 |
| :--- | :--- | :--- |
| **Language & Runtime** | Java 21 LTS | 가상 스레드(Virtual Thread) 호환성 및 최신 언어 스펙(Record, Pattern Matching, Switch) 활용 |
| **Backend Framework** | Spring Boot 3.3.x, Spring Framework 6 | 최신 엔터프라이즈 표준 프레임워크 및 AOP, Tx 모듈 활용 |
| **SDK Architecture** | Spring Boot Starter (`@AutoConfiguration`) | 비즈니스 서비스에 `@EnableDaramSdk` 또는 스타터 의존성만 추가하면 모든 기능이 자동 빈 등록되도록 설계 |
| **Database** | H2 (File-based: PostgreSQL Mode) | 외부 DB 설치 없이 즉시 구동 가능하며, 프로세스 종료 후에도 데이터가 영구 보존되는 파일 모드 채택 |
| **Database Access** | Spring Data JDBC / JdbcTemplate | JPA 영속성 컨텍스트 오버헤드 없이 명확하고 예측 가능한 쿼리 수행 및 아웃박스 트랜잭션 원자성 보장 |
| **Resilience & Fault Tolerance** | Resilience4j (CircuitBreaker, Retry, Bulkhead) | Spring Cloud Netflix Hystrix의 Deprecated에 따른 모던 표준 라이브러리 채택 |
| **Frontend** | React 18, Vite, TypeScript | 빠른 HMR 개발 생산성 및 타입 안정성 확보 |
| **Build & CI** | Maven Multi-Module | `daram-common`, `daram-management-api`, `daram-sdk-spring-boot-starter`, `daram-test-agent` 간의 의존성 분리 및 독립 배포 구조 |

---

## 5. 검증 및 테스트 결과 (Verification & Quality Assurance)

- **전체 단위/통합 테스트:** 18개 테스트 시나리오 **100% Pass**
- **실서버 3단 포트(8080, 8081, 3000) E2E 런타임 통합 검증:**
  1. **Management API (:8080)**: Actuator Health `UP`, Flyway V1/V2 스키마 자동 마이그레이션, Seed Data(금융 보안 관리자 5종, 프로젝트, 암호화 시크릿, DEV 스냅샷) 초기화, 2FA OTP 1단계 로그인(세션 발급 & OTP 요구) 및 RBAC 401 차단 정상 검증.
  2. **Sample Receiver Service (:8081)**:
     - **설정 동기화**: Management API(:8080)와 주기적 폴링을 통해 최신 불변 스냅샷(v1) 수신 및 로컬 캐싱 확인.
     - **분산 Saga & Outbox**: 재고 선점 $\rightarrow$ 포인트 차감 $\rightarrow$ PG 결제 승인의 3단계 파이프라인 완결 및 Outbox 이벤트 비동기 디스패치 정상 확인.
     - **분산 멱등성 가드 (`@Idempotent`)**: 동일 주문 ID(`ORD-2026-001`) 재요청 시 비즈니스 로직 재실행 없이 캐시된 200 OK 복원 즉시 반환 확인.
     - **LIFO 자동 보상 롤백**: PG 가상 장애 주입 시 완료된 포인트 차감 및 재고 선점 단계의 정확한 LIFO 역순 롤백 및 `COMPENSATED` 전이 검증.
     - **외부 연동 호출 (`PartnerApiClient`)**: 봉투 암호화된 API Key 복호화 및 Resilience Executor(서킷/재시도) 경유 모의 PG사 결제 승인 정상 확인.
  3. **Admin Web Console (:3000)**: Vite Dev Server 구동, 정적 리소스 로딩 및 `/api` Reverse Proxy를 통한 8080 백엔드 연동 100% 정상 작동 확인.
- **주요 단위 검증 테스트 케이스:**
  1. `IdempotentAspectTest`: SpEL 키 추출, 동시 요청 409 Conflict 차단, 캐시된 이전 200 응답 즉시 복원, 실패 시 락 해제
  2. `JdbcOutboxStoreTest`: 비즈니스 트랜잭션 롤백 시 아웃박스 이벤트 원자적 롤백 증명, PENDING 탐색, 재시도 초과 FAILED 격리
  3. `SagaCoordinatorTest`: 3단계 파이프라인 정상 완결 및 3단계 실패 시 완료된 1, 2단계의 LIFO 역순 자동 롤백 증명
