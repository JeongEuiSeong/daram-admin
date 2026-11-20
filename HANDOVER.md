# Daram Platform 프로젝트 인수인계 및 동기화 문서 (HANDOVER.md)

- **최종 업데이트 일시:** 2026-11-20
- **프로젝트명:** Daram Platform (`daram-admin`)
- **프로젝트 성격:** 엔터프라이즈 백엔드 공통 프레임워크 겸 금융권 수준 관리자 플랫폼
- **대상 저장소:** `https://github.com/JeongEuiSeong/daram-admin.git`

---

## 1. 현재 시스템 구축 현황 (1단계 완료 요약)

### 1.1 분산 거버넌스 & 트랜잭션 안전성 (Core SDK)
1. **분산 멱등성 가드 (`@Idempotent`)**:
   - SpEL 및 HTTP 헤더 기반 멱등키 추출
   - 처리 중 동시 요청 409 Conflict 차단 및 완료 요청 200 캐시 응답 즉시 복원
   - `releaseOnFailure` 실패 락 해제 지원
2. **트랜잭셔널 아웃박스 (`DaramOutboxPublisher`, `JdbcOutboxStore`)**:
   - 비즈니스 DB 커밋과 아웃박스 이벤트 저장의 단일 DB 트랜잭션 원자성 보장
   - `afterCommit` 비동기 카프카 디스패치 및 `OutboxRelayScheduler` 지수 백오프 자동 재발행 (최소 1회 전송)
3. **분산 Saga 오케스트레이터 (`SagaCoordinator`)**:
   - Fluent Builder DSL 기반 Action & Compensate 체이닝
   - 실패 시 완료된 Step들에 대해 LIFO(역순) 보상 트랜잭션 자동 실행 및 상태 영속화

### 1.2 금융권 수준의 보안 & 인가 거버넌스 (Management API & UI)
1. **RFC 6238 2FA Google OTP (TOTP)**: 30초 주기, ±1 슬롯 오차 허용, HmacSHA1
2. **계정 보호 정책**: 5회 비밀번호/OTP 실패 시 계정 격리(LOCKED), 90일 미접속 휴면(DORMANT) 전환, SUPER_ADMIN 원클릭 해제
3. **세션 보안**: HttpOnly, SameSite=Strict, Path=/ 쿠키, 15분 유휴 만료, 다중 로그인 시 구 세션 강제 무효화
4. **RBAC & 감사 추적**: API/화면 403 차단, 페이지 접근 로그, 변경 전/후 JSON Diff 감사 로그

### 1.3 모듈 구조
- `daram-common`: 공통 모델, DTO, 암호화(`CryptoUtil`, `HashUtil`, `MaskingUtil`)
- `daram-management-api`: 관리자 백엔드 (H2 파일 DB, 포트 8080)
- `daram-sdk-spring-boot-starter`: 애플리케이션 임베디드 SDK (멱등성, 아웃박스, 사가, 레질리언스, 스냅샷 동기화)
- `daram-test-agent`: 폐쇄망/외부 연동 사전 진단 에이전트 (포트 8089)
- `daram-admin-ui`: React 18, Vite, Tailwind CSS 관리 콘솔
- `sample-receiver-service`: E2E 실시간 검증용 샘플 서비스 (포트 8081)

---

## 2. 2단계 로드맵: 적응형 부하 제어 & 서킷 브레이커 가디언 (Adaptive Load Shedding & Circuit Breaker Guardian)

### 2.1 개발 목표
대규모 트래픽 급증 및 외부 연동사(PG, 금융망, SMS 등)의 장애 상황에서 서비스 다운을 방지하고 시스템 가용성을 능동적으로 보호하는 지능형 회복 탄력성(Resilience) 가디언 시스템 구축.

### 2.2 세부 구현 과제
1. **적응형 부하 제어 (Adaptive Load Shedding / Concurrency Limiter)**:
   - 시스템 리소스(CPU 사용률, 힙 메모리, 요청 응답 지연시간 P99) 및 큐 인입 속도 기반 동적 Concurrency Limit 제어 (Netflix CoDel / TCP Vegas 알고리즘 모티브)
   - 임계치 초과 시 중요도가 낮은 백그라운드/비핵심 트래픽을 선제적으로 차단(429 Too Many Requests / 503)하여 핵심 결제 트랜잭션 보호
2. **지능형 서킷 브레이커 가디언 (Circuit Breaker Guardian)**:
   - Resilience4j CircuitBreaker의 상태(Closed, Open, Half-Open) 및 실패율, 지연시간 실시간 메트릭 수집
   - **카나리 프로빙(Canary Probing)**: Half-Open 상태에서 안전한 트래픽 점진적 허용 및 자동 복구
   - **Dynamic Reconfiguration & Fallback 오케스트레이션**: 외부 장애 시 즉시 대체 Fallback 라우팅
3. **관리자 콘솔 거버넌스 & 원격 Kill-Switch (Admin Console & Telemetry)**:
   - Admin UI 실시간 서킷 상태 대시보드 및 지표 시각화
   - 관리자 비상 수동 개입: 원클릭 강제 Open(Kill-Switch) / 강제 Close(Reset) 거버넌스 API 및 감사 로그 연동
   - SDK $\leftrightarrow$ Management API 간 서킷 상태 변경 이벤트 실시간 푸시/동기화
4. **검증 및 포트폴리오 업데이트**:
   - 단위/통합 테스트 및 `sample-receiver-service` 대상 가상 장애 부하 주입 검증
   - `PORTFOLIO.md` 심층 분석(Why, Architecture, Tech Stack, Fail-safe) 및 기능 목록 동기화
