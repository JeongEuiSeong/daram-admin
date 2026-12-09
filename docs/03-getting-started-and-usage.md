# 03. 설치, 빌드, 실행 및 SDK 사용 가이드

## 1. 개발 환경 요구사항

- **Java:** OpenJDK 21 LTS (macOS Homebrew 기준 `/opt/homebrew/opt/openjdk@21`, `pom.xml` 타깃 바이트코드 Java 17)
- **Maven:** 3.10+ (루트의 [`mvnw`](file:///Users/jes/workspace/daram-admin/mvnw) 래퍼 사용 가능)
- **Node.js & npm:** Node v20+ (현재 환경 v26 / npm v11), [`daram-admin-ui`](file:///Users/jes/workspace/daram-admin/daram-admin-ui/package.json) 빌드·구동용

---

## 2. 빌드 및 전체 테스트 실행

```bash
# 1. 플랫폼 핵심 4개 모듈 클린 빌드 + 단위/통합 테스트 (130개 테스트 전원 실행)
./mvnw clean install

# 2. 샘플 비즈니스/배치 서비스 패키징 (~/.m2 에 install된 SDK 사용)
./mvnw -f sample-receiver-service/pom.xml clean package

# 3. Admin Web Console TypeScript 검사 & 프로덕션 정적 번들 빌드
npm install --prefix daram-admin-ui
npm run build --prefix daram-admin-ui
```

---

## 3. 로컬 서버 구동 순서 (3-Port E2E 구성)

> [!IMPORTANT]
> [AGENTS.md](file:///Users/jes/workspace/daram-admin/AGENTS.md) 규칙에 따라 `8080`, `8081`, `3000` 서버 프로세스는 **직접 테스트가 필요할 때만 기동**하고 확인 후 종료해야 합니다.

### 1) Management API (`:8080`) 기동
```bash
java -Dserver.port=8080 -jar daram-management-api/target/daram-management-api-1.0.0-SNAPSHOT.jar
```
- 기동 시 Flyway `V1` ~ `V3`가 자동 적용되며 `./data/daramdb.mv.db`에 영구 저장됩니다.
- 헬스체크: `curl http://localhost:8080/actuator/health` $\rightarrow$ `{"status":"UP"}`

### 2) Sample Business & Batch Service (`:8081`) 기동
```bash
java -Dserver.port=8081 -jar sample-receiver-service/target/sample-receiver-service-0.0.1-SNAPSHOT.jar
```
- 기동 시 `:8080`에서 최신 스냅샷을 내려받고, `@DaramBatchJob` 핸들러(`daily-settlement`, `expired-order-cleanup`)를 등록해 스케줄을 동기화합니다.

### 3) Admin Web Console (`:3000`) 기동
```bash
npm run dev --prefix daram-admin-ui
```
- 접속 URL: `http://localhost:3000` ([vite.config.ts](file:///Users/jes/workspace/daram-admin/daram-admin-ui/vite.config.ts)가 `/api` 요청을 `http://localhost:8080`으로 프록시)

*(선택)* 폐쇄망 테스트 에이전트(`:8089`)가 필요하면 `java -jar daram-test-agent/target/daram-test-agent-1.0.0-SNAPSHOT.jar`로 기동합니다.

---

## 4. 시드(초기) 계정 및 Google OTP 로그인 방법

> 일반 사용자의 권한은 프로젝트별 역할(`OPERATOR`/`VIEWER`)이며, 사용자 관리는 `OPERATOR`가 자기 프로젝트 범위에서 아이디 정확 일치로 멤버를 추가·변경·회수합니다. 프로젝트 생성·보관·영구 삭제는 `admin`(`SUPER_ADMIN`) 전용 "프로젝트 관리" 화면에서 수행합니다.

초기 DB 생성 시 [DataInitializer.java](file:///Users/jes/workspace/daram-admin/daram-management-api/src/main/java/com/daram/admin/management/security/DataInitializer.java#L46-L52)가 아래 5개 계정을 등록합니다:

| 아이디 | 초기 비밀번호 | 역할 / 권한 그룹 | 상태 | OTP 시크릿 키 (Base32) |
| :--- | :--- | :--- | :--- | :--- |
| `admin` | `DaramMaster2026!#` *(로컬 DB에서 `password1!`로 재설정했을 수 있음)* | `SUPER_ADMIN` (전 프로젝트 + 프로젝트 관리·감사 로그·계정 관리) | `ACTIVE` | `JBSWY3DPEHPK3PXP` |
| `operator1` | `Operator2026!#` | `OPERATOR` (배정된 프로젝트의 읽기/쓰기 + 해당 프로젝트 멤버·사용자 관리) | `ACTIVE` | `JBSWY3DPEHPK3PXQ` |
| `viewer1` | `Viewer2026!#` | `VIEWER` (배정된 프로젝트 **읽기 전용**) | `ACTIVE` | `JBSWY3DPEHPK3PXT` |
| `locked_user` | `Locked2026!#` | `OPERATOR` | `LOCKED` (5회 실패 잠금 시연용) | `JBSWY3DPEHPK3PXR` |
| `dormant_user` | `Dormant2026!#` | `VIEWER` | `DORMANT` (100일 미접속 휴면 시연용) | `JBSWY3DPEHPK3PXS` |

### 6자리 OTP 번호 즉시 생성 (터미널)
Google Authenticator 앱에 시크릿 키를 등록하거나, 터미널에서 아래 명령어로 `admin` 계정의 현재 6자리 OTP를 생성할 수 있습니다:
```bash
python3 -c "import hmac,hashlib,time,struct,base64; s='JBSWY3DPEHPK3PXP'; k=base64.b32decode(s); c=int(time.time()//30); h=hmac.new(k,struct.pack('>Q',c),hashlib.sha1).digest(); o=h[-1]&0x0f; print(f'OTP: {(struct.unpack(\">I\",h[o:o+4])[0]&0x7fffffff)%1000000:06d}')"
```

---

## 5. 신규 비즈니스/배치 서비스에 SDK 연동하기

### 5.1. Maven 의존성 및 설정 ([`DaramSdkProperties.java`](file:///Users/jes/workspace/daram-admin/daram-sdk-spring-boot-starter/src/main/java/com/daram/admin/sdk/config/DaramSdkProperties.java))
```xml
<dependency>
    <groupId>com.daram.admin</groupId>
    <artifactId>daram-sdk-spring-boot-starter</artifactId>
    <version>1.0.0-SNAPSHOT</version>
</dependency>
```
```yaml
daram:
  sdk:
    enabled: true
    management-url: http://localhost:8080
    project-key: sample-service
    env-type: DEV                # DEV | QA | PROD
    local-cache-dir: ./data      # 스냅샷 로컬 백업 폴더
    sync-interval-ms: 5000
    heartbeat-interval-ms: 15000
    batch:
      enabled: true              # 배치 워커가 아니라면 false 권장
      sync-interval-ms: 5000
      command-poll-interval-ms: 3000
      lock-ttl-seconds: 300
      heartbeat-interval-ms: 60000 # 실행 중 락 TTL 연장 + 진행률 보고 주기 (lock-ttl 보다 충분히 짧게)
```

### 5.2. 분산 멱등성 + Saga + Outbox 사용 예
([DistributedTransactionSampleController.java](file:///Users/jes/workspace/daram-admin/sample-receiver-service/src/main/java/com/example/receiver/controller/DistributedTransactionSampleController.java) 참고)
```java
@PostMapping("/checkout")
@Idempotent(key = "#request.orderId", ttlSeconds = 300)
public ResponseEntity<?> checkout(@RequestBody OrderRequest request) {
    SagaResult<OrderContext> result = sagaCoordinator.builder(ctx)
        .sagaId(request.getOrderId())
        .name("ORDER_CHECKOUT")
        .step("RESERVE_STOCK")
            .action(c -> reserveStock(c))
            .compensate(c -> releaseStock(c))
        .step("PG_CHARGE")
            .action(c -> partnerApiClient.post("charge", Map.of(), c.toChargeReq(), PgRes.class))
            .compensate(c -> cancelPg(c))
        .execute();

    if (result.isSuccess()) {
        outboxPublisher.publish("order.completed", request.getOrderId(), payload);
    }
    return ResponseEntity.ok(result);
}
```

### 5.3. 배치 잡 핸들러 작성 예 (`Strict DB-First`)
([SampleBatchJobs.java](file:///Users/jes/workspace/daram-admin/sample-receiver-service/src/main/java/com/example/receiver/batch/SampleBatchJobs.java) 참고)
```java
@Component
public class SettlementBatchJob {

    @DaramBatchJob(key = "daily-settlement") // name, cron, description은 Admin DB에서 관리
    public void run(DaramBatchContext ctx) {
        String targetDate = ctx.getParam("targetDate", "2026-12-01");
        for (Target item : loadTargets(targetDate)) {
            if (ctx.isStopRequested()) {       // Admin UI [강제 중단] 수신 시 안전 종료
                ctx.markStopped();
                return;
            }
            process(item);
            ctx.incrementSuccess();
        }
    }
}
```

---

## 6. 로컬 개발 DB(`H2`) 관련 팁
- DB 파일 위치: `./data/daramdb.mv.db` (`.gitignore` 대상)
- 초기 상태로 완전히 리셋하고 싶다면 `8080` 프로세스를 중지한 뒤 `./data/daramdb*` 파일을 삭제하고 다시 기동하면 Flyway `V1~V3`와 `DataInitializer`가 깨끗하게 재실행됩니다.
- **참고:** `admin` 계정의 비밀번호가 5회 실패로 잠기고 다른 `SUPER_ADMIN` 계정이 없을 때는, 로컬 H2 DB를 리셋하거나 H2 `AUTO_SERVER=TRUE` 연결로 `users` 테이블의 `status='ACTIVE', failed_login_attempts=0` 복구가 필요합니다.
