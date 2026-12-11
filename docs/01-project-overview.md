# 01. 프로젝트 목적, 아키텍처 및 모듈 구성

## 1. 프로젝트 목적 (Why Daram Platform?)

현대의 마이크로서비스(MSA) 및 금융·전자상거래 백엔드 시스템에서는 다음과 같은 문제가 반복해서 발생합니다.

1. **비즈니스 서비스마다 공통 인프라 코드 중복 구현:** 외부 API 타임아웃/서킷 브레이커, 인증키 복호화, 중복 결제 방지(`@Idempotent`), Transactional Outbox, 분산 트랜잭션 보상(Saga), 분산 배치 락 등을 매 서비스가 따로 구현하면 품질 편차와 장애 위험이 커집니다.
2. **하드코딩된 설정과 재배포 비용:** 외부 API URL, 타임아웃, 피처 플래그, 운영 정책, 배치 실행 주기(`cron`)가 코드/`application.yml`에 고정되어 있으면 긴급 변경 시마다 서비스를 재빌드·재배포해야 합니다.
3. **중앙 API Gateway 방식의 SPOF 병목:** 모든 외부 파트너 API 트래픽이 중앙 프록시 서버를 거치면 프록시가 단일 장애점(SPOF)이 되고 네트워크 홉이 증가합니다.
4. **금융권 수준의 통제·감사 부재:** 관리자 콘솔의 2FA(Google OTP), 무차별 대입 잠금, 메뉴/API 이중 RBAC, 변경 전/후 Diff 감사 로그, 배치 오클릭 방지 등이 필수입니다.

**Daram Platform**은 이를 해결하기 위해 **"Control Plane(중앙 관리/통제) ↔ Embedded Runtime SDK(서비스 내장 실행)"** 분리 구조를 채택한 엔터프라이즈 백엔드 공통 프레임워크 겸 관리자 플랫폼입니다.

---

## 2. 전체 아키텍처 (3-Plane 분리 구조)

```mermaid
flowchart TB
    subgraph ControlPlane ["Control Plane (관리/통제 평면: :8080, :3000)"]
        AdminUI["daram-admin-ui (:3000)<br/>React 18 + Vite + TypeScript"]
        MgmtAPI["daram-management-api (:8080)<br/>Spring Boot 3.3 + Flyway + Security"]
        DBA[(DB A: Management DB<br/>설정 스냅샷, 시크릿, RBAC, 감사로그,<br/>배치 마스터, 명령 큐, 중앙 DB 락)]
        AdminUI -->|"HttpOnly Session Cookie (/api)"| MgmtAPI --> DBA
    end

    subgraph RuntimePlane ["Runtime Plane (비즈니스/배치 실행 평면: :8081 등)"]
        BizApp["Business / Batch Service<br/>(예: sample-receiver-service)"]
        SDK["daram-sdk-spring-boot-starter<br/>- ConfigSyncClient / LocalSnapshotStore<br/>- @Idempotent / SagaCoordinator / Outbox<br/>- PartnerApiClient (Resilience4j)<br/>- DaramBatchCoordinator (@DaramBatchJob)"]
        DBB[(Service DB B / C<br/>주문·결제 또는 배치 결과 원장<br/>+ daram_outbox_events)]
        BizApp --> SDK
        BizApp --> DBB
    end

    subgraph TestPlane ["Test Plane (진단 에이전트: :8089)"]
        Agent["daram-test-agent (:8089)<br/>DNS/TCP/TLS 진단 & 모의 API 실행"]
    end

    ExtAPI["외부 파트너 API (PG사 / 제휴사)"]
    Kafka[["Apache Kafka (선택적 확장)"]]

    SDK -. "1. 5초 폴링: 스냅샷/시크릿/배치Cron 동기화<br/>2. 3초 폴링: 수동 배치 명령 Claim & 중앙 락<br/>3. 3초 배치 전송: 호출 텔레메트리" .-> MgmtAPI
    SDK -->|"직접 호출 (SPOF 제거, 서킷/재시도/시크릿 적용)"| ExtAPI
    SDK -.->|"Outbox Dispatcher"| Kafka
    MgmtAPI -.->|"폐쇄망/격리망 사전 테스트"| Agent --> ExtAPI
```

### 핵심 설계 철학
- **No Central Proxy Bottleneck:** 비즈니스 서비스는 외부 API 호출 시 관리 서버를 거치지 않고 SDK(`PartnerApiClient`)가 로컬 캐시된 스냅샷을 사용해 **직접 호출**합니다.
- **Fail-Safe (관리 서버 장애 격리):** `daram-management-api`(`:8080`)가 일시 중단되더라도 비즈니스 서비스는 로컬 디스크(`./data/daram-snapshot.json`)와 메모리에 캐시된 마지막 정상 스냅샷·배치 스케줄을 유지해 무중단으로 동작합니다.
- **Pull 기반 통신:** 방화벽·사설망·오토스케일링 환경에서도 동작하도록 워커/서비스가 `8080`으로 하트비트·설정 동기화·배치 명령 선점(Claim)을 Pull 합니다.

---

## 3. 모듈 및 디렉토리 구조

| 모듈 / 디렉토리 | 빌드 포함([pom.xml](file:///Users/jes/workspace/daram-admin/pom.xml)) | 기본 포트 | 역할 및 책임 |
| :--- | :---: | :---: | :--- |
| [`daram-common`](file:///Users/jes/workspace/daram-admin/daram-common/pom.xml) | O | - | 공통 도메인 모델(`ConfigurationSnapshot`, `BatchConfigSyncDto` 등), Enum, AES-GCM/SHA-256/민감정보 마스킹 유틸 |
| [`daram-management-api`](file:///Users/jes/workspace/daram-admin/daram-management-api/pom.xml) | O | `8080` | Control Plane 백엔드 (인증/2FA/RBAC, 설정 머징/검증/승인/스냅샷, 시크릿 봉투 암호화, 텔레메트리 수집, 정기 작업 거버넌스 & 중앙 DB 락) |
| [`daram-sdk-spring-boot-starter`](file:///Users/jes/workspace/daram-admin/daram-sdk-spring-boot-starter/pom.xml) | O | - | 각 서비스에 탑재하는 임베디드 Spring Boot Starter SDK (동기화, `@Idempotent`, Outbox, Saga, `PartnerApiClient`, `@DaramBatchJob`) |
| [`daram-test-agent`](file:///Users/jes/workspace/daram-admin/daram-test-agent/pom.xml) | O | `8089` | 폐쇄망/특정 네트워크 존에서 DNS/TCP/TLS 연결 진단 및 사전 API 테스트를 수행하는 독립 에이전트 |
| [`daram-admin-ui`](file:///Users/jes/workspace/daram-admin/daram-admin-ui/package.json) | 별도(Vite) | `3000` | React 18 + TypeScript + TailwindCSS 기반 관리자 웹 콘솔 (13개 RBAC 메뉴 제공) |
| [`sample-receiver-service`](file:///Users/jes/workspace/daram-admin/sample-receiver-service/pom.xml) | 독립 `pom.xml` | `8081` | Daram SDK를 실제로 소비하는 실증용 비즈니스 & 배치 서비스 (주문 Saga/Outbox/Idempotent, Outbound PG 호출, Mock PG, 샘플 배치 2종 포함) |
| [`docker`](file:///Users/jes/workspace/daram-admin/docker/docker-compose.yml) | - | - | 로컬 인프라/컨테이너 구성용 Compose 정의 |
| `data/` | `.gitignore` | - | 로컬 파일 모드 H2 DB(`daramdb.mv.db`) 및 SDK 로컬 스냅샷 저장 위치 |

---

## 4. 리포지토리(모노레포) 및 다중 데이터베이스(3-DB) 구성 기준

### 4.1. 왜 현재 모노레포 구조를 유지하나요?
- `daram-common`, `daram-management-api`, `daram-sdk-spring-boot-starter`, `daram-admin-ui`, `daram-test-agent`는 **하나의 플랫폼 제품**으로서 DTO 스펙·API 계약·UI가 동시에 진화하므로 단일 리포지토리에 두는 것이 원자적 변경과 통합 테스트에 유리합니다.
- `daram-admin-ui`를 독립 배포(Nginx/S3/Vercel)하더라도 Maven과 빌드 의존성이 0%이므로 `npm run build` 및 CI 경로 필터(`paths: ['daram-admin-ui/**']`)로 쉽게 단독 배포할 수 있습니다.
- 반면 **`sample-receiver-service`**(및 향후 실무 비즈니스 API/배치 서비스들)는 SDK의 소비자이므로 이미 별도 `pom.xml`로 분리되어 있으며, 실무에서는 `daram-sdk-spring-boot-starter`를 Maven 저장소에 배포하고 비즈니스 서비스는 별도 레포지토리로 분리합니다.

### 4.2. 3-DB 분리 아키텍처 지원 (DB A / DB B / DB C)
동일한 `daram-sdk-spring-boot-starter`를 쓰면서 아래와 같이 데이터베이스를 완전히 분리해 운영할 수 있습니다:
1. **DB A (Admin 전용):** `daram-management-api`만 접속. 설정, 시크릿, 감사로그, 배치 스케줄, 중앙 DB 분산 락 저장.
2. **DB B (비즈니스 API 서버):** API 서버가 수신한 주문·결제·웹훅 데이터를 저장 (`daram.sdk.batch.enabled=false`). 필요시 DB B 내 `daram_outbox_events` 사용.
3. **DB C (배치 서비스):** 배치 워커가 `PartnerApiClient`로 외부 API를 호출해 수집·정산한 결과를 저장 (`daram.sdk.batch.enabled=true`). 배치 스케줄과 분산 락은 REST API로 DB A를 이용하므로 DB C에 배치 제어 테이블이 불필요.
