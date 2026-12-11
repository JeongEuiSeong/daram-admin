# 04. 향후 로드맵 및 앞으로 해야 할 일 (Roadmap & Next Steps)

이 문서는 Daram Platform의 현재 시점 이후로 진행할 기능 고도화 및 프로덕션 하드닝 과제 목록입니다. 다른 AI 도구나 개발자가 작업을 이어받을 때 이 우선순위를 기준으로 진행하시면 됩니다.

---

## 🚀 Phase 로드맵 (우선순위 순)

### 1. [기능] 2단계: 적응형 부하 제어 & 서킷 브레이커 가디언 (Adaptive Load Shedding & Circuit Breaker Guardian)
- **목표:** 외부 연동 지연이나 트래픽 폭증 시 시스템 전체 붕괴를 막고 실시간 관제/긴급 차단을 지원합니다.
- **구현 항목:**
  1. **SDK (`daram-sdk-spring-boot-starter`):**
     - 시스템 부하(CPU, 메모리, 응답 지연시간 P95/P99) 및 큐 포화도를 감지해 동시 처리 한도를 동적으로 조절하는 Concurrency Limiter (TCP Vegas / CoDel 스타일).
     - 저우선순위/백그라운드 트래픽 조기 거절(`429 Too Many Requests` / `503 Service Unavailable`)로 핵심 결제 경로 보호.
     - `DaramResilienceExecutor`에서 Resilience4j CircuitBreaker 실시간 상태(`CLOSED` / `OPEN` / `HALF_OPEN`), 실패율, Slow Call 지표 추출 및 Half-Open 단계 **Canary Probing(점진 복구)** / 대체 PG Fallback 라우팅 지원.
  2. **Management API & Admin UI:**
     - 실시간 서킷 상태 수집 엔드포인트 및 Admin UI 대시보드 시각화.
     - 운영자가 장애 PG를 즉시 수동 차단(`Force Open`)하거나 복구(`Force Close`)하는 **원클릭 비상 제어 + 감사 로그 기록**.

---

### 2. [기능] 멀티 타깃 웹훅(Webhook) 고도화
*(2026-12-01 설계 합의 완료 — [HANDOVER.md](file:///Users/jes/workspace/daram-admin/HANDOVER.md#L88-L94) 참고)*
- **목표:** 고객 요청을 비즈니스 DB에 저장한 뒤, 여러 대의 외부/파트너 서버로 결과를 누락·중복 없이 안전하게 웹훅 전송합니다.
- **구현 항목:**
  1. **수신처별 Outbox Row 분리 (Per-Target Outbox):** 한 건으로 묶어 보내 부분 실패 시 중복 전송되는 사고를 막기 위해, 수신처(`destinationTopic` / 타깃 API ID)별로 `daram_outbox_events` Row를 쪼개어 원자적 저장.
  2. **`WebhookOutboxDispatcher` 구현:** `OutboxMessageDispatcher` 구현체를 통해 각 수신처에 등록된 `PartnerApiClient`(서킷 브레이커·시크릿·타임아웃·텔레메트리)로 HTTP 웹훅 전송 및 HMAC 위변조 방지 서명(`X-Webhook-Signature`) 헤더 추가.
  3. **HOL Blocking 방지:** [OutboxRelayScheduler.java](file:///Users/jes/workspace/daram-admin/daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/outbox/OutboxRelayScheduler.java)가 느린/장애 서버로 인해 다른 정상 서버 전송까지 지연되지 않도록 수신처별 병렬/격리 디스패치 구조로 개선.
  4. **Outbox 선택적 비활성화:** Outbox를 쓰지 않는 서비스(예: 단순 조회·적재용 배치 서비스 DB C)를 위해 `daram.sdk.outbox.enabled=false` 설정 지원.
  5. *(대규모 확장 시)* 수신처가 수십~수백 곳 이상으로 늘어나면 기존 `KafkaOutboxMessageDispatcher` + 컨슈머 그룹별 Fan-out 구조로 전환.

---

### 3. [프로덕션 하드닝] 실무 운영 전환 필수 개선 사항 (Technical Debt & Hardening)

현재 MVP/포트폴리오 단계에서 실무 프로덕션 투입 전 반드시 다듬어야 할 기술 과제들입니다:

1. **PostgreSQL / MySQL 방언 호환성 개선 (`JdbcOutboxStore`):**
   - 현재 [JdbcOutboxStore.java](file:///Users/jes/workspace/daram-admin/daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/outbox/JdbcOutboxStore.java#L37-L50)의 자동 DDL에 H2 기준 `CLOB` 타입이 하드코딩되어 있습니다.
   - 실무 PostgreSQL(DB A/B/C 분리 환경)에서는 `TEXT` 타입을 쓰거나 Flyway/DDL 마이그레이션으로 위임하고 `auto-create-table` 옵션을 두어야 합니다.
2. **분산 저장소 확장 (`MemoryIdempotencyStore`, `MemorySagaStateStore`, 세션 저장소):**
   - 현재 `@Idempotent` 락/캐시([MemoryIdempotencyStore.java](file:///Users/jes/workspace/daram-admin/daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/idempotency/MemoryIdempotencyStore.java))와 [MemorySagaStateStore.java](file:///Users/jes/workspace/daram-admin/daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/saga/MemorySagaStateStore.java), 그리고 Management API 세션 스토어가 인메모리 기반입니다.
   - API 서버(`:8080` 또는 `:8081`)를 2대 이상 이중화하려면 **Redis 기반 구현체(`RedisIdempotencyStore`, Spring Session Redis)**를 추가해야 합니다.
3. **최고관리자 전원 잠김(Admin Lockout) 복구 장치:**
   - 현재 시드에는 `SUPER_ADMIN` 계정이 `admin` 1명뿐이라 5회 오류 잠김 시 API로 자가 해제가 불가합니다.
   - 보조 `SUPER_ADMIN` 시드 계정을 1개 더 두거나, 서버 내부 CLI/비상 복구 절차를 마련하는 것을 권장합니다.
4. **배포 및 CI/CD 파이프라인 구성:**
   - GitHub Actions에 `paths` 필터 기반 모듈별 CI/CD (`deploy-api.yml`, `deploy-ui.yml`) 추가.
   - [daram-admin-ui](file:///Users/jes/workspace/daram-admin/daram-admin-ui) 전용 Nginx `Dockerfile` 작성 (정적 번들 서빙 + `/api` $\rightarrow$ `daram-management-api:8080` Same-Origin 리버스 프록시 구성, 쿠키 `Secure` 플래그 운영 프로필 분리).
5. **SDK 소비 서비스 분리 실증 (3-DB / 독립 레포 시연):**
   - 현재 `sample-receiver-service`에 통합되어 있는 API 서버와 배치 워커를 별도 서비스(예: `:8081` API + DB B, `:8082` 배치 워커 + DB C)로 분리하거나, 멀티 인스턴스(`8081`, `8082`) 2대를 동시에 띄워 중앙 DB 분산 락 실전 E2E 테스트 추가.

---

### 4. [기능] 4단계: 외부 연동 Mock & 카오스 시뮬레이터
- PG사·알림 API 등 외부 시스템 연동 시 Admin 콘솔 또는 테스트 프로필에서 **가상 지연(Latency)**, **간헐적 500/503 에러**를 인젝션하여 서킷 브레이커와 Saga 보상 트랜잭션의 회복탄력성을 검증하는 카오스 테스트 기능 추가.

---

### 5. [완료] 서비스별 기대 정책 누락 관리 콘솔 표시 (설정 경계 C안)
- 하트비트로 서비스가 선언한 정책 목록을 전송 → 관리 콘솔에 누락 표시. 관리 API·UI·마이그레이션 포함.
- B안(기동 시 위치 검사 + 정책 선언, [05. 설정 경계 기준](file:///Users/jes/workspace/daram-admin/docs/05-configuration-boundary.md)) 완료 후 착수.
- **결과:** 하트비트가 선언·기본값 정책 키를 보고하고(Flyway V9), 정책·모니터링·배포 승인 화면에서 서비스별 누락을 표시한다. 배포 경고는 차단하지 않는다.

---

## 📋 작업 착수 체크리스트 (다른 AI 도구 / 개발자용)

새로운 기능을 개발할 때는 항상 아래 순서를 준수합니다:
1. [AGENTS.md](file:///Users/jes/workspace/daram-admin/AGENTS.md) 및 [PORTFOLIO.md](file:///Users/jes/workspace/daram-admin/PORTFOLIO.md) 확인 (규칙 1~3 숙지).
2. `daram-common` $\rightarrow$ `daram-management-api` (Flyway `V4__...` 순차 추가) $\rightarrow$ `daram-sdk-spring-boot-starter` $\rightarrow$ `daram-admin-ui` 순으로 계약 일치 구현.
3. `./mvnw clean install` + `npm run build --prefix daram-admin-ui` 전체 통과 확인.
4. [PORTFOLIO.md](file:///Users/jes/workspace/daram-admin/PORTFOLIO.md)의 기능 명세, Deep Dive(Why/How/Tech/Fail-safe), ADR, QA 테스트 결과 최신화.
5. `8080`/`8081`/`3000` 서버를 테스트용으로 띄웠다면 작업 완료 직후 반드시 종료.
