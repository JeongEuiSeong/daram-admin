# Enterprise Backend Operations Platform (`daram_admin`)

> 사내 다중 Spring Boot 서비스의 외부 파트너 API 연동 및 운영 정책을 중앙에서 안전하게 관리하는 통합 운영 플랫폼

---

## 1. 아키텍처 개요

본 플랫폼은 중앙 프록시(API Gateway)로 인한 SPOF와 네트워크 병목을 원천 제거하고, 서비스 안정성을 극대화하기 위해 **Embedded Runtime (SDK) + Control Plane (Management) + Test Plane (Agent)** 분리 구조를 채택했습니다.

```
                         Management Plane (포트: 8080)
+----------------------------------------------------------------+
| Admin Web UI (React/Vite/Tailwind)                            |
|  - 프로젝트/환경/외부 연동 계층 관리 (System -> Group -> API)    |
|  - 기능 켜기/끄기 / 운영 설정값 / 보안 키                        |
|  - 설정 변경·배포 / 저장 전 점검 / PROD 승인 / 배포 이력·되돌리기 |
|  - 호출 기록 / 연동 테스트 / 작업 기록                           |
+-------------------------------+--------------------------------+
                                |
                         Management API (Spring Boot 3.5 / Java 17)
                                |
               +----------------+----------------+
               | (Transactional Outbox)         | (REST / mTLS)
               v                                v
       Runtime Plane                    Test Plane (포트: 8089)
+-------------------------------+ +-------------------------------+
| Spring Boot Application       | | Test Agent                    |
|  [daram-sdk-starter 탑재]     | |  - 격리망 / 폐쇄망 배포         |
|  - 로컬 스냅샷 캐시 (Fail-safe)| |  - DNS / TCP / TLS 연결 진단  |
|  - RestClient 파트너 API 호출 | |  - API 사전 테스트 호출 실행   |
|  - Resilience4j (서킷/재시도) | |  - 마스킹된 진단 결과 반환     |
|  - Feature Flag / Policy 로컬 | +---------------+---------------+
|  - 비동기 Telemetry 메트릭 수집|                 |
+---------------+---------------+                 |
                |                                 |
                +----------------+----------------+
                                 | (Direct Partner Traffic)
                                 v
                       External API Providers
```

---

## 2. 모듈 구성

| 모듈 | 역할 | 주요 기술 |
|---|---|---|
| **`daram-common`** | 공통 도메인 모델, 불변 스냅샷(v1.0), DTO, AES-GCM-256 암호화, 해시, 민감정보 마스킹 유틸 | Java 17, Jackson, Lombok |
| **`daram-management-api`** | 관리 플랫폼 백엔드 (계층 상속 머징 엔진, 정적 검증, 승인 워크플로, Outbox 이벤트, 시크릿 암호화, RBAC, 감사) | Spring Boot 3.5, JPA, Flyway, H2 / PostgreSQL, Security |
| **`daram-sdk-spring-boot-starter`** | 클라이언트 임베디드 SDK (디스크/메모리 캐시, RestClient 래퍼, Resilience4j, Feature Flag, Telemetry 수집) | Spring Boot AutoConfiguration, Resilience4j, RestClient |
| **`daram-test-agent`** | 폐쇄망/프로젝트 경계 전용 독립 테스트 에이전트 (DNS/TCP/TLS 사전 진단 및 API 모의 호출) | Spring Boot 3.5, Network Sockets, SSLContext |
| **`daram-mcp-server`** | 조회 전용 MCP 서버 (팀원의 MCP 키를 관리 API에 그대로 전달, 배치 상태 조회 도구 3개) | Spring Boot 3.5, Spring AI MCP Server (stateless Streamable HTTP) |
| **`daram-admin-ui`** | 10대 핵심 운영 메뉴를 제공하는 현대적인 관리자 웹 콘솔 | React 18, Vite, TypeScript, Tailwind CSS, Lucide Icons |

---

## 3. 핵심 설계 및 거버넌스 규칙

1. **무중단성 (Fail-safe):** Management API 서버가 다운되더라도, SDK를 탑재한 애플리케이션은 로컬 디스크 및 메모리에 캐시된 마지막 정상 스냅샷으로 중단 없이 외부 API를 호출합니다.
2. **계층적 설정 상속:** `Global → Project → Environment (DEV / QA / PROD)` 3단계 머징 모델로 상위 설정을 상속받고 필요한 부분만 오버라이드합니다.
3. **엄격한 배포 거버넌스:**
   - DEV / QA: 정적 검증(`VALIDATED`) 후 즉시 배포 가능.
   - PROD: 승인 필수(`APPROVED`). **작성자 본인의 승인(Self-approval)은 시스템 차원에서 원천 차단**됩니다.
4. **시크릿 보안:** 스냅샷에는 시크릿 원문이 포함되지 않으며(`SecretReference`만 포함), 마스터 키 기반 AES-GCM-256 Envelope Encryption으로 격리 보관됩니다.
5. **장애 대응 및 재시도 방어:** 멱등성이 확인되지 않은(`isIdempotent=false`) POST/PATCH/DELETE 요청에 대한 임의 자동 재시도를 차단하여 외부 결제/주문의 중복 실행을 방지합니다.
6. **관측성 및 개인정보 보호:** 주민번호, 카드번호, 휴대전화, 이메일, 인증 토큰은 자동 정규식 마스킹 처리되며, 상세 Body 조회 시 감사 로그에 영구 기록됩니다. (보관주기: 통계 90일, Body 7일 자동 삭제)

---

## 4. 빠른 시작 가이드

### 4.1 백엔드 전체 빌드 및 테스트
```bash
./mvnw clean test   # 5개 모듈 총 872개 테스트 (common 6, management-api 627, sdk-starter 108, test-agent 28, mcp-server 103)
```

### 4.2 Management API 서버 실행 (포트: 8080)
```bash
./mvnw -pl daram-management-api spring-boot:run
```
> `spring-boot:run`은 `local` 프로필로 실행됩니다(`java -jar`로 띄울 때는 `-Dspring.profiles.active=local` 지정). 이 프로필에서만 `DataInitializer`가 동작해 기본 프로젝트(`sample-service`), DEV 스냅샷, 관리자 계정(`admin`, `operator1`, `approver1`)이 자동 세팅됩니다.

### 4.3 Test Agent 실행 (포트: 8089)
```bash
DARAM_AGENT_TOKEN="$(openssl rand -hex 32)" DARAM_AGENT_ALLOWED_TARGETS=localhost:8080 \
  ./mvnw -pl daram-test-agent spring-boot:run
```
> 토큰(32자 이상)이 없으면 기동하지 않습니다. 호출할 때 `X-Daram-Agent-Token` 헤더로 같은 값을 보내며, `DARAM_AGENT_ALLOWED_TARGETS`에 적은 대상(`host`, `host:port`, `*.suffix`, 쉼표 구분)에만 접속합니다. 목록이 비면 모두 거부합니다.

### 4.4 Admin Web UI 실행 (포트: 3000)
```bash
cd daram-admin-ui
npm install
npm run dev
```
브라우저에서 `http://localhost:3000`에 접속하여 관리 콘솔을 사용할 수 있습니다.

---

## 5. 애플리케이션 SDK 도입 예시

### 5.1 의존성 추가 (`pom.xml`)
```xml
<dependency>
    <groupId>com.daram.admin</groupId>
    <artifactId>daram-sdk-spring-boot-starter</artifactId>
    <version>1.0.0-SNAPSHOT</version>
</dependency>
```

### 5.2 `application.yml` 설정
```yaml
daram:
  sdk:
    enabled: true
    project-key: "sample-service"
    env-type: "DEV"
    management-url: "http://localhost:8080"
```

### 5.3 파트너 API 호출 및 Feature Flag / Policy 사용
```java
@Service
@RequiredArgsConstructor
public class PaymentService {

    private final PartnerApiClient partnerApiClient;
    private final FeatureFlagClient featureFlagClient;
    private final SystemPolicyClient systemPolicyClient;

    public PaymentResponse charge(String userId, PaymentRequest request) {
        // 1. Feature Flag 로컬 평가 (0ms 레이턴시)
        boolean isNewFlow = featureFlagClient.evaluate("NEW_CHECKOUT_FLOW", userId, null);

        // 2. System Policy 조회
        int maxLimit = systemPolicyClient.getInt("MAX_DAILY_CHARGE_LIMIT", 1000000);

        // 3. 외부 PG API 호출 (URL, 인증, 타임아웃, 서킷브레이커, 텔레메트리 자동 계측)
        return partnerApiClient.post(
            "charge",           // daram에 등록된 API ID
            Map.of(),          // Path Variables
            request,           // Request Body
            PaymentResponse.class
        );
    }
}
```
