# Enterprise Backend Operations Platform (daram_admin) 작업 계획서

- **문서 버전:** 1.0 (Completed)
- **작성일:** 2026-11-18
- **기반 문서:** [PRD.md](file:///Users/jes/workspace/daram_admin/PRD.md)
- **대상 저장소:** `daram_admin`
- **상태:** ✅ Phase 1 ~ Phase 5 전체 초기 개발 완료

---

## 1. 프로젝트 요약 및 핵심 목표

### 1.1 프로젝트 정의
본 프로젝트는 여러 Spring Boot 기반 서비스들이 외부 사업자 API(PG, 인증, 충전소, 외부 파트너 등)를 안전하고 표준화된 방식으로 연동·운영할 수 있도록 중앙에서 지원하는 **사내 Backend Integration & Operations Platform**입니다.

### 1.2 핵심 아키텍처 특징
1. **Embedded Runtime (중앙 프록시 제거):** 외부 API 호출 트래픽이 관리 서버를 거치지 않고 각 애플리케이션의 Embedded SDK를 통해 직접 호출되어 단일 장애점(SPOF)과 네트워크 병목을 방지합니다.
2. **Control Plane / Runtime Plane 완전 분리:** 관리 플랫폼(Management Plane)에 장애가 발생하더라도 각 서비스는 로컬에 캐시된 최신 정상 설정 스냅샷(Immutable Snapshot)을 기반으로 중단 없이 외부 API를 호출합니다.
3. **계층적 설정 상속 및 안전한 배포:** `Global → Project → Environment(DEV/QA/PROD)` 상속 모델, Draft 기반 변경, 정적 검증, PROD 승인 절차(작성자 승인 차단), 불변 스냅샷 배포 및 롤백을 제공합니다.
4. **Secret 격리 & 보안:** 스냅샷에는 시크릿 원문이 포함되지 않고 참조자(Secret Reference)만 포함되며, Vault 연동 및 DB 봉투 암호화(Envelope Encryption)를 지원합니다.
5. **격리된 테스트 플레인 (Test Agent):** 망 분리·폐쇄망 환경에서도 실제 런타임과 동일한 네트워크/인증 조건으로 사전 검증할 수 있는 독립형 Test Agent를 제공합니다.

---

## 2. 전체 시스템 모듈 구조

```
daram_admin (Root)
├── daram-common                 # 공통 DTO, 도메인 모델, 에러 코드, 암호화/해시/마스킹 유틸
├── daram-management-api         # 관리 플랫폼 백엔드 (설정/승인/스냅샷/RBAC/감사/Telemetry 수집)
├── daram-sdk-spring-boot-starter# 클라이언트 탑재용 SDK (로컬 캐시, RestClient, Resilience4j, 플래그/정책)
├── daram-test-agent             # 폐쇄망/프로젝트별 네트워크 테스트 실행 에이전트
├── daram-admin-ui               # 관리자 웹 콘솔 (React / TypeScript / Tailwind CSS / Vite)
└── docker                       # 로컬 개발 및 테스트용 컨테이너 인프라 (PostgreSQL)
```

---

## 3. 단계별 상세 작업 수행 결과 (Phased Roadmap)

### Phase 1: 플랫폼 기초 및 핵심 설정 배포 파이프라인 (Platform Foundation)
> **목표:** 프로젝트/환경 등록, 설정 계층 관리, Draft/검증/승인/Publish 파이프라인, 기초 SDK 및 스냅샷 동기화 구현

- [x] **Task 1.1: 프로젝트 표준 환경 및 멀티모듈 스켈레톤 구축**
  - Java 17 LTS, Spring Boot 3.3.5, Maven Multi-module 구성 완료
  - `./mvnw` 래퍼 스크립트 및 `docker-compose.yml` (PostgreSQL 16) 구성 완료
- [x] **Task 1.2: daram-common 핵심 도메인 모델 정의**
  - 도메인 모델(ExternalSystem, ApiGroup, ApiDefinition, ConfigurationSnapshot v1.0, SecretReference) 구현 완료
  - AES-GCM-256 CryptoUtil, SHA-256 & Deterministic HashUtil, MaskingUtil 구현 및 단위 테스트 완료
- [x] **Task 1.3: daram-management-api 저장소 및 DB 마이그레이션 (Flyway)**
  - H2 & PostgreSQL 호환 `V1__init_schema.sql` 스크립트 작성
  - JPA Entity 11종 및 Spring Data JPA Repository 구현 완료
- [x] **Task 1.4: 설정 상속 엔진 및 정적 검증기 (Static Validator)**
  - `Global → Project → Environment` 3계층 상속 및 Override 머징 엔진(`ConfigurationMergeService`) 구현 완료
  - URL, Method, Timeout 범위, Secret 존재 여부 정적 검증기(`StaticValidationService`) 구현 완료
- [x] **Task 1.5: Draft / Approval / Publish / Rollback 워크플로**
  - Draft 생성, 편집 및 상태 관리(`DraftService`) 구현 완료
  - PROD 승인 워크플로 및 작성자 본인 승인 차단(`ApprovalService`) 구현 완료
  - 불변 스냅샷 생성, Transactional Outbox 이벤트 기록, 롤백(`PublishService`) 구현 완료
- [x] **Task 1.6: Secret Provider 구현**
  - DB 봉투 암호화(Envelope Encryption) Provider(`DbEnvelopeSecretProvider`) 구현 완료
- [x] **Task 1.7: RBAC 및 관리자 감사 로그(Audit Log)**
  - Spring Security 및 CORS, 감사 로깅 서비스(`AuditLogService`) 구현 완료
- [x] **Task 1.8: daram-sdk 기본 기능 (Core SDK)**
  - 로컬 디스크/메모리 캐시(`LocalSnapshotStore`), 폴링 클라이언트(`ConfigurationSyncClient`), `PartnerApiClient` 구현 완료
- [x] **Task 1.9: Phase 1 통합 검증**
  - 상속, 검증, 승인, 배포, 롤백 단위/통합 테스트 100% 통과

---

### Phase 2: 런타임 안정성 및 운영 거버넌스 (Runtime Resilience & Governance)
> **목표:** Resilience4j 결합, Feature Flag, System Policy, Telemetry 수집 및 기초 모니터링 구현

- [x] **Task 2.1: SDK 고장 방지(Resilience) 모듈 탑재**
  - Resilience4j 연동 (CircuitBreaker, Exponential Backoff Retry, RateLimiter)
  - 멱등성이 없는 요청의 임의 재시도 방어 로직 구현 완료
- [x] **Task 2.2: Feature Flag 엔진 구현**
  - SDK 로컬 메모리 기반 무지연 평가 엔진(`FeatureFlagClient`)
  - 결정론적 해시(Deterministic Hashing) 0~100% 롤아웃 및 화이트리스트 사용자 매칭 완료
- [x] **Task 2.3: System Policy 관리 및 타입 안전 조회**
  - `SystemPolicyClient`: String, Integer, Double, Boolean, JSON 타입 안전 조회 구현 완료
- [x] **Task 2.4: 런타임 인스턴스 헬스 & 버전 리포팅**
  - 인스턴스 하트비트 주기적 전송 및 서버 상태 기록 구현 완료
- [x] **Task 2.5: Telemetry 수집 파이프라인 (Metric & History)**
  - SDK 논블로킹 버퍼링(`TelemetryClient`) 및 Management Ingestion API(`TelemetryIngestionController`) 연동 완료
- [x] **Task 2.6: Phase 2 통합 검증**
  - 재시도 제한, 플래그 평가, 정책 조회 단위/통합 테스트 100% 통과

---

### Phase 3: 테스트 플레인 및 고급 관측성 (Test & Advanced Observability)
> **목표:** 독립형 Test Agent, API 테스트 콘솔, 선택적 상세 페이로드 추적, 데이터 보관 주기 자동화

- [x] **Task 3.1: daram-test-agent 독립 서비스 구현**
  - 포트 8089 독립 기동 가능한 Spring Boot 서비스 구현 완료
  - DNS 해석, TCP 연결, TLS 핸드셰이크 사전 진단(`ConnectivityDiagnosticService`) 구현 완료
  - Test Agent 경유 실제 API 호출 및 마스킹 결과 반환(`TestExecutionService`) 구현 완료
- [x] **Task 3.2: API Test Console (Management API & Agent API)**
  - Agent 엔드포인트(`/api/v1/agent/diagnose`, `/api/v1/agent/execute`) 연동 완료
- [x] **Task 3.3: 선택적 상세 페이로드 추적 (Body Tracing)**
  - TracingMode(OFF, ERROR_ONLY, ALL)에 따른 Body 수집 및 정규식 마스킹(`MaskingUtil`) 적용 완료
  - 페이로드 열람 시 감사 로그 기록 연동 완료
- [x] **Task 3.4: 데이터 보관 수명주기(TTL) 관리**
  - `DataRetentionScheduler`: 7일 지난 페이로드, 90일 지난 호출 기록 매일 자동 삭제 배치 구현 완료
- [x] **Task 3.5: Phase 3 통합 검증**
  - Test Agent 진단 및 실패 핸들링 테스트 통과

---

### Phase 4: 관리자 프론트엔드 (Admin UI Console)
> **목표:** 직관적이고 완성도 높은 웹 콘솔 구현 (PRD 10대 핵심 메뉴 대응)

- [x] **Task 4.1: UI 기반 프로젝트 세팅 및 디자인 시스템**
  - React 18, Vite, TypeScript, Tailwind CSS, Lucide Icons 환경 구성 완료
- [x] **Task 4.2: 대시보드 화면 (`DashboardPage.tsx`)**
  - 총 호출 수, 성공률, 실패 수, 적용 스냅샷 버전, 거버넌스 상태 요약
- [x] **Task 4.3: 프로젝트 및 API 연동 관리 화면 (`ApiConfigPage.tsx`)**
  - External System → API Group → API 트리 뷰 및 Resilience/인증 세부 속성 표시
- [x] **Task 4.4: 거버넌스 및 배포 관리 화면 (`DraftPublishPage.tsx`)**
  - Draft JSON 뷰어, 정적 검증, PROD 승인 요청 / 승인 / 반려, 불변 스냅샷 Publish 버튼
- [x] **Task 4.5: 스냅샷 버전 & 롤백 화면 (`SnapshotsPage.tsx`)**
  - 불변 스냅샷 이력 테이블 및 1-Click 과거 버전 롤백
- [x] **Task 4.6: Feature Flag & Policy 관리 화면 (`FeatureFlagsPage.tsx`, `SystemPoliciesPage.tsx`)**
  - 롤아웃 프로그레스 바, 타깃 사용자 목록, 정책 타입별 값 조회
- [x] **Task 4.7: 시크릿 관리 화면 (`SecretsPage.tsx`)**
  - 시크릿 마스킹 목록 및 신규 AES-GCM 암호화 시크릿 등록 모달
- [x] **Task 4.8: API 모니터링 & 테스트 콘솔 (`MonitoringPage.tsx`, `TestConsolePage.tsx`)**
  - 호출 이력 테이블, 마스킹된 요청/응답 Body 모달, Agent 경유 네트워크 진단/호출 콘솔
- [x] **Task 4.9: 감사 로그 화면 (`AuditLogsPage.tsx`)**
  - 모든 관리/승인/조회 행위 불변 이력 뷰어

---

### Phase 5: 프로덕션 하드닝 및 최종 릴리스 (Production Hardening & Docs)
> **목표:** 비기능 요구사항 검증, 부하/장애 테스트, 문서화 및 릴리스 패키징

- [x] **Task 5.1: 백엔드 전체 모듈 통합 컴파일 및 테스트 검증**
  - `./mvnw clean test` 전체 성공 (`BUILD SUCCESS`, 실패 0건)
- [x] **Task 5.2: 프론트엔드 프로덕션 번들 빌드 검증**
  - `npm run build` 정적 번들 빌드 완료 (`dist/index.html` 생성)
- [x] **Task 5.3: README.md 및 실행 가이드 작성**
  - 아키텍처 다이어그램, 모듈별 안내, 실행 방법 및 SDK 도입 가이드 작성 완료
