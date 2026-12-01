# Daram Platform 프로젝트 인계 및 컨텍스트 동기화 가이드 (HANDOVER.md)

이 문서는 **다른 컴퓨터나 새로운 환경의 Antigravity 에이전트에게 이전 작업의 모든 맥락, 의사결정, 규칙, 시스템 아키텍처 기억을 100% 전달하기 위한 인계서**입니다.

---

## 📌 1. 다른 컴퓨터에서 에이전트 깨우기 (One-Click Kickoff Prompt)

다른 컴퓨터에서 리포지토리를 클론(`git clone`)한 후, **Antigravity 채팅창에 아래 문구를 그대로 복사하여 붙여넣으세요**:

```markdown
우리는 지금 Daram Platform (엔터프라이즈 백엔드 공통 프레임워크 겸 금융권 수준 관리자 플랫폼)을 개발 중이야.
프로젝트 루트의 HANDOVER.md, AGENTS.md, PORTFOLIO.md를 정독하고 너의 기억을 완전히 동기화해줘.
동기화가 끝나면 현재 상태와 다음으로 진행할 작업(2단계: 적응형 부하 제어 & 서킷 브레이커 가디언 등)을 간결하게 요약해서 보고해줘.
```

---

## 📌 2. 핵심 프로젝트 정체성 및 목표
- **프로젝트 성격:** 단순한 관리자 툴(Admin)을 넘어, 분산 환경(MSA)에서 필수적인 기술을 Spring Boot SDK 스타터(`daram-sdk-spring-boot-starter`)로 제공하는 **엔터프라이즈 백엔드 공통 프레임워크 & 금융 보안 거버넌스 플랫폼**.
- **포트폴리오 목표:** 금융권 및 엔터프라이즈 백엔드 아키텍처 수준의 기술 역량을 증명하기 위한 프로젝트.

---

## 📌 3. 절대 준수 규칙 (Non-Negotiable Rules)
1. **포트폴리오 문서([PORTFOLIO.md](file:///Users/jes/workspace/daram-admin/PORTFOLIO.md)) 필수 동기화:**
   - 기능 개발, 보안 정책, 아키텍처 변경, 테스트 검증 작업 시마다 `PORTFOLIO.md`의 기능 목록, 심층 분석(Why/How), 적용 기술, 테스트 결과를 즉시 업데이트해야 함.
2. **서버 프로세스 제어 원칙:**
   - `8080`, `3000`, `8081` 등 서버 프로세스는 **사용자가 구동을 요청했을 때만 기동**하며, 테스트가 끝나면 **즉시 종료**하여 백그라운드 리소스 점유를 방지함.
3. **파일 링크 원칙:**
   - 파일 참조 시 반드시 clickable한 `file:///` 형식 마크다운 링크 제공.

---

## 📌 4. 현재까지 완료된 작업 내역

### 1) 금융권 수준의 보안 & 인가 거버넌스 (Management API & Admin UI)
- **2FA Google OTP (RFC 6238 TOTP):** 관리자 로그인 시 모바일 OTP 2차 인증 강제.
- **5회 실패 계정 잠금 (`LOCKED`):** 비밀번호 및 OTP 5회 연속 실패 시 계정 격리 (트랜잭션 롤백 격리 처리 완료), 최고관리자(`SUPER_ADMIN`) 원클릭 언락.
- **90일 미접속 휴면 전환 (`DORMANT`):** 장기 미접속 방치 계정 자동 차단.
- **안전한 세션 쿠키:** `DARAM_SESSION_ID` (HttpOnly, SameSite=Strict), 15분 유휴 타임아웃, 중복 로그인 시 구 세션 즉시 만료.
- **RBAC 이중 차단:** 화면 UI 비활성화뿐 아니라 백엔드 인터셉터(`RbacAccessInterceptor`)를 통한 직접 API 호출 403 Forbidden 차단.
- **감사 로그:** 화면 접근 감사로그(`page_access_logs`) 및 데이터 변경 전/후 Diff 감사로그(`audit_logs`).
- **영구 보존 DB:** H2 파일 모드(`jdbc:h2:file:./data/daramdb;AUTO_SERVER=TRUE;MODE=PostgreSQL`).

### 2) 1단계: 분산 트랜잭션 & 멱등성 거버넌스 (SDK 프레임워크)
- **`@Idempotent` 분산 멱등성 가드:**
  - SpEL / Header 키 추출, In-Progress 상태 시 409 Conflict 동시성 방어, 기처리 완료 시 캐시된 이전 성공 응답(`ResponseEntity` 상태/바디) 즉시 복원 반환, 실패 시 락 자동 해제(`releaseOnFailure`).
- **트랜잭셔널 아웃박스 (`JdbcOutboxStore` / `DaramOutboxPublisher`):**
  - 비즈니스 로직과 동일한 DB 물리 트랜잭션으로 원자적 저장 (롤백 시 아웃박스 이벤트도 함께 롤백됨을 단위 테스트로 증명).
  - 트랜잭션 커밋 완료 직후(`afterCommit`) 비동기 발행 트리거.
  - 미전송 PENDING 메시지 5초 주기 지수 백오프 자동 복구 스케줄러 (`OutboxRelayScheduler`, At-least-once delivery).
  - Kafka 발행기(`KafkaOutboxMessageDispatcher`) 및 멱등적 컨슈머 헤더 주입(`X-Event-Id` 등).
  - 데드레터(FAILED) 격리 및 수동 재시도 리셋 API.
- **분산 Saga 보상 트랜잭션 오케스트레이터 (`SagaCoordinator`):**
  - Fluent Builder DSL (Step별 Action & Compensate 정의).
  - 실행 도중 예외 발생 시 완료된 이전 단계들을 역순(LIFO)으로 자동 보상 롤백.
- **실무 검증:** `sample-receiver-service`에 주문 결제 API(`/api/sample/orders/checkout`) 연동 및 8080/8081/3000 E2E 실시간 검증 완료.

### 3) 분산 배치 거버넌스 & Kill-Switch 안전장치 (Control Plane ↔ SDK Worker)
- **Strict DB-First 배치 마스터 & 동적 Cron 재스케줄링:**
  - 워커 코드는 `@DaramBatchJob(key = "...")` 식별자만 선언하고 `name`/`description`/`cron`/`enabled`는 DB(`batch_jobs`)가 원천 관리. 미등록 워커 키 자동 생성 차단.
  - Admin UI에서 Cron 변경 시 문법 검증 + 다음 실행 시각 미리보기 + `configVersion` 증가, 워커(`DaramBatchCoordinator`)가 5초 주기 폴링으로 재배포 없이 `CronTrigger` 교체.
- **Pull 기반 수동 실행/중단 & 중앙 DB 분산 락:**
  - `batch_trigger_commands` 원자적 선점(`claimCommandAtomically`) 및 `batch_distributed_locks` 중앙 DB 락으로 다중 워커 중복 실행 원천 차단.
- **Kill-Switch 2단계 오클릭 방지 안전장치:**
  - `ACTIVE → KILLED` 전환 시 중단 사유 필수 입력(감사 로그 기록) + `jobKey` 직접 타이핑 재확인 모달 + 상단 지속 경고 배너 적용.

---

## 📌 5. 기술 스택 & 개발 환경 스펙
- **Java:** OpenJDK 21 LTS (경로: `JAVA_HOME=/opt/homebrew/opt/openjdk@21`)
- **Spring Boot:** 3.3.5, Spring Framework 6.1.14
- **Node.js:** v26+ / npm v11+ (Frontend Vite/React 구동 시)
- **Build Tool:** Maven 3.10+ (`./mvnw clean package` / `install`)
- **Maven 컴파일 팁:** 시스템 기본 Java가 21이 아닐 경우 `export JAVA_HOME=/opt/homebrew/opt/openjdk@21`로 Java 21을 지정 후 빌드.

---

## 📌 6. 다음 진행 예정 작업 (Next Steps)
사용자와 합의된 단계별 로드맵 중 **다음 우선순위 후보**:
1. **2단계: 적응형 부하 제어 & 서킷 브레이커 가디언 (Adaptive Load Shedding & Circuit Breaker Guardian)**
   - 시스템 리소스(CPU, 메모리, 지연시간 P99) 및 큐 포화도 기반 동적 Concurrency Limit 제어
   - Resilience4j CircuitBreaker 상태(Closed/Open/Half-Open) 메트릭 실시간 수집 및 카나리(Canary) 자동 복구
   - Admin UI 실시간 서킷 상태 관제 대시보드 및 비상 원클릭 수동 강제 차단(Force Open) / 강제 복구(Force Close) 거버넌스 API
2. **4단계: 외부 연동 Mock & 카오스 시뮬레이터**
   - PG사, SMS 알림 등 외부 시스템 연동 시 가상 지연(Latency), 간헐적 500 에러를 인젝션하여 회복탄력성 테스트 지원
3. **멀티 타깃 웹훅(Webhook) 고도화 백로그 (2026-12-01 논의)**
   - **배경:** 고객 요청을 DB에 저장한 뒤 **여러 대의 외부/파트너 서버로 결과를 안정적으로 전파(웹훅)**해야 하는 요구사항 대응.
   - **현재 구조 기반 1차 고도화 방향 (Outbox Row 분리 + `PartnerApiClient` 연동):**
     - 한 번에 여러 서버로 묶어 보내지 않고(부분 실패 시 중복 전송 방지), 수신처(`destinationTopic` / 타깃 API ID)별로 `daram_outbox_events` 행(Row)을 쪼개서 원자적 저장하여 서버별 성공/실패/재시도를 완벽히 독립 격리.
     - `WebhookOutboxDispatcher`(`OutboxMessageDispatcher` 구현체)를 추가해 각 수신처에 등록된 `PartnerApiClient`(서킷 브레이커, 인증 시크릿, 타임아웃, 텔레메트리) 경유 HTTP 웹훅 전송 및 HMAC 서명(`X-Webhook-Signature`) 지원.
     - 장애 서버로 인한 HOL Blocking(직렬 순차 대기) 방지를 위해 `OutboxRelayScheduler`의 수신처별 격리/병렬 디스패치 개선 및 Outbox on/off 프로퍼티(`daram.sdk.outbox.enabled`) 추가.
   - **대규모 확장 방향:** 수신처가 수십~수백 곳 이상으로 증가할 경우 기존 `KafkaOutboxMessageDispatcher` + 컨슈머 그룹별 Fan-out 구조로 전환.
