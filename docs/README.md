# Daram Platform 문서 허브 (`docs/`)

이 디렉토리는 **Daram Platform (`daram-admin`)**의 목적, 아키텍처, 전체 기능, 실행·SDK 사용 방법, 그리고 향후 진행해야 할 작업(로드맵 & 백로그)을 다른 AI 도구나 신규 개발자가 빠르게 이해할 수 있도록 정리한 종합 기술 문서입니다.

---

## 📚 문서 구성

| 문서 | 대상 / 목적 | 핵심 내용 |
| :--- | :--- | :--- |
| **[01. 프로젝트 개요 및 아키텍처](file:///Users/jes/workspace/daram-admin/docs/01-project-overview.md)** | 전체 시스템 조감도 파악 | 프로젝트 목적, 3-Plane 아키텍처, 6개 모듈 구성, 모노레포 유지 기준, 3-DB 분리 구성 |
| **[02. 기능 명세, DB 스키마 및 API](file:///Users/jes/workspace/daram-admin/docs/02-features-and-architecture.md)** | 구현 범위 및 기술 상세 확인 | 금융권 보안(2FA/RBAC/감사로그), 설정/시크릿 배포, SDK 분산 거버넌스, 정기 작업(배치) 거버넌스, V1~V10 스키마, SDK 클라이언트 키 인증, REST API 맵 |
| **[03. 설치, 실행 및 SDK 사용 가이드](file:///Users/jes/workspace/daram-admin/docs/03-getting-started-and-usage.md)** | 로컬 실행, 테스트 및 개발 연동 | 빌드/테스트, 3-포트 기동, 시드 계정 & Google OTP 생성, 비즈니스 서비스 SDK 코드 예제, SDK 클라이언트 키 적용·ENFORCE 전환 절차 |
| **[04. 향후 로드맵 및 해야 할 일](file:///Users/jes/workspace/daram-admin/docs/04-roadmap-and-next-steps.md)** | 다음 작업 착수 | 2단계 부하 제어 & 서킷 가디언, 멀티 타깃 웹훅 고도화, 프로덕션 하드닝 과제, 카오스 시뮬레이터 |
| **[05. 설정 경계 기준 (k8s ↔ 다람)](file:///Users/jes/workspace/daram-admin/docs/05-configuration-boundary.md)** | 값의 위치 판단, 운영 전환 | 판단 질문 2개, 표준 환경 변수 4개, `config-boundary.mode` WARN→STRICT 전환, 정책 선언, 기동 요약 로그 읽는 법 |

---

## 🤖 AI 도구 및 에이전트를 위한 빠른 컨텍스트 요약

1. **프로젝트 정체성:** 단순 백오피스(Admin)를 넘어, 분산 시스템 공통 기술(멱등성·아웃박스·사가·회복탄력성·동적 배치)을 Spring Boot Starter SDK로 제공하고 중앙 콘솔에서 금융권 수준의 보안·감사·설정을 통제하는 **엔터프라이즈 백엔드 공통 프레임워크 겸 관리자 플랫폼**.
2. **필수 프로젝트 규칙 ([AGENTS.md](file:///Users/jes/workspace/daram-admin/AGENTS.md)):**
   - **규칙 1:** 유의미한 기능 개발·아키텍처 변경·리팩토링 시 루트의 [PORTFOLIO.md](file:///Users/jes/workspace/daram-admin/PORTFOLIO.md)를 반드시 동기화할 것.
   - **규칙 2:** `8080`, `8081`, `3000` 등 서버 프로세스는 **사용자가 요청했을 때만 기동**하고 테스트 종료 후 즉시 종료할 것.
   - **규칙 3:** 파일 참조 시 클릭 가능한 `file:///` 마크다운 링크 사용 및 명확한 한국어 응답.
3. **현재 상태 요약 (2026-12 기준):**
   - **완료:** 금융 보안/RBAC, 설정/시크릿 파이프라인, 1단계 SDK 분산 거버넌스(`@Idempotent`, Outbox, Saga), Admin UI 화면별 등록/수정 + 2중 권한 가드, 분산 배치 거버넌스(Strict DB-first, 동적 Cron, 중앙 DB 분산 락, Kill-Switch 2단계 안전장치), 서비스별 SDK API 키 인증(PERMISSIVE→ENFORCE 전환)과 4-eyes 승인 강화(작성자·요청자 분리).
   - **검증:** 백엔드 4개 모듈 총 220개 테스트 100% Pass + `sample-receiver-service` 패키징 + `daram-admin-ui` 빌드 통과.
   - **다음 우선 과제:** [04-roadmap-and-next-steps.md](file:///Users/jes/workspace/daram-admin/docs/04-roadmap-and-next-steps.md) 참고.

---

## 🔗 관련 루트 문서
- [AGENTS.md](file:///Users/jes/workspace/daram-admin/AGENTS.md) — 에이전트 최상위 작업 규칙
- [HANDOVER.md](file:///Users/jes/workspace/daram-admin/HANDOVER.md) — 에이전트 간 컨텍스트 인계서
- [PORTFOLIO.md](file:///Users/jes/workspace/daram-admin/PORTFOLIO.md) — 기술 포트폴리오 (Deep Dive & ADR & QA 결과)
- [README.md](file:///Users/jes/workspace/daram-admin/README.md) — 프로젝트 기본 소개
