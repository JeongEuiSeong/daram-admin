# 03. 설치, 빌드, 실행 및 SDK 사용 가이드

## 1. 개발 환경 요구사항

- **Java:** OpenJDK 21 LTS (macOS Homebrew 기준 `/opt/homebrew/opt/openjdk@21`, `pom.xml` 타깃 바이트코드 Java 17)
- **Maven:** 3.10+ (루트의 [`mvnw`](file:///Users/jes/workspace/daram-admin/mvnw) 래퍼 사용 가능)
- **Node.js & npm:** Node v20+ (현재 환경 v26 / npm v11), [`daram-admin-ui`](file:///Users/jes/workspace/daram-admin/daram-admin-ui/package.json) 빌드·구동용

---

## 2. 빌드 및 전체 테스트 실행

```bash
# 1. 플랫폼 핵심 4개 모듈 클린 빌드 + 단위/통합 테스트 (318개 테스트 전원 실행)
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
java -Dserver.port=8080 -Dspring.profiles.active=local -jar daram-management-api/target/daram-management-api-1.0.0-SNAPSHOT.jar
```
- `local` 프로필이 개발용 마스터키와 샘플 데이터를 켭니다. 프로필 없이 실행하면 마스터키가 없어 기동이 실패합니다.
- 기동 시 Flyway `V1` ~ `V10`이 자동 적용되며 `./data/daramdb.mv.db`에 영구 저장됩니다.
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

*(선택)* 폐쇄망 테스트 에이전트(`:8089`)가 필요하면 환경 변수 `DARAM_AGENT_TOKEN`(32자 이상)과 `DARAM_AGENT_ALLOWED_TARGETS`(예: `localhost:8080`)를 지정하고 `java -jar daram-test-agent/target/daram-test-agent-1.0.0-SNAPSHOT.jar`로 기동합니다. 호출할 때는 `X-Daram-Agent-Token` 헤더에 토큰을 넣습니다.

---

## 4. 시드(초기) 계정 및 Google OTP 로그인 방법

> 일반 사용자의 권한은 프로젝트별 역할(`OPERATOR`/`VIEWER`)이며, 사용자 관리는 `OPERATOR`가 자기 프로젝트 범위에서 아이디 정확 일치로 멤버를 추가·변경·회수합니다. 프로젝트 생성·보관·영구 삭제는 `admin`(`SUPER_ADMIN`) 전용 "프로젝트 관리" 화면에서 수행합니다.

> [!WARNING]
> 아래 계정은 공개된 값이므로 로컬에서만 씁니다. `daram.seed.enabled=true`(`local` 프로필)일 때만 생성됩니다.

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
    client-key: ${DARAM_SDK_CLIENT_KEY:}  # 관리 콘솔에서 발급받은 서비스별 키 (5.4 참고)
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

### 5.4. 서비스에 SDK 클라이언트 키 넣기

Management API는 SDK 경로(`/api/v1/sync/**`, `/api/v1/telemetry/**`)를 서비스별 API 키로 인증하고, 키가 속한 프로젝트·환경 밖의 데이터 접근을 막습니다. 키는 서비스(클라이언트) 단위로 발급합니다. 예: `ysg` / `DEV` / `ysg-batch-households`.

1. `admin`(`SUPER_ADMIN`)으로 로그인해 **프로젝트 관리 $\rightarrow$ 해당 프로젝트 $\rightarrow$ SDK 클라이언트**에서 환경과 클라이언트 이름(소문자·숫자·`-`, 3~48자)을 입력해 등록합니다.
2. 발급 모달에 키가 **한 번만** 표시됩니다. 안전한 곳에 옮긴 뒤 "저장했습니다"를 체크해야 모달이 닫히며, 닫으면 다시 볼 수 없습니다(분실 시 교체로 재발급). 서버에는 해시만 저장됩니다.
3. 서비스 쪽에는 환경 변수 `DARAM_SDK_CLIENT_KEY`(또는 `daram.sdk.client-key`)로 주입합니다. 쿠버네티스에서는 Secret에 담아 참조합니다. 키는 저장소·로그에 남기지 말고 값은 직접 입력하세요.

```yaml
# 키 값은 직접 채워 넣습니다. 아래는 형식 예시일 뿐입니다.
apiVersion: v1
kind: Secret
metadata:
  name: ysg-batch-households-sdk
  namespace: lab
type: Opaque
stringData:
  DARAM_SDK_CLIENT_KEY: "<발급받은-키>"
---
# Deployment 컨테이너 설정 일부
env:
  - name: DARAM_SDK_CLIENT_KEY
    valueFrom:
      secretKeyRef:
        name: ysg-batch-households-sdk
        key: DARAM_SDK_CLIENT_KEY
```

- **교체:** 패널의 "교체"에서 유예 시간(1~168시간, 기본 24)을 정하면 새 키가 발급되고, 유예 동안은 이전 키도 유효합니다. 그 안에 서비스의 Secret을 새 키로 바꿔 재배포하세요.
- **폐기:** 유출이 의심되면 즉시 폐기합니다(이전 키는 바로 401). 폐기는 여러 번 호출해도 안전합니다.
- **유출 대응 절차:** 폐기 후 같은 이름(예: `ysg/DEV/ysg-batch`)으로 다시 등록하면 같은 클라이언트가 되살아나 새 키가 발급됩니다. 새 키를 서비스의 `DARAM_SDK_CLIENT_KEY`에 반영해 재배포하면 끝납니다.
- **증상:** 서비스 로그에 키 관련 ERROR가 반복되면 키·환경(`env-type`)·프로젝트 키(`project-key`)가 발급 범위와 일치하는지 확인합니다. `401 SDK_AUTH_INVALID`는 잘못된·폐기·만료 키, `403 SDK_SCOPE_MISMATCH`는 키의 프로젝트·환경과 요청 값 불일치입니다. 스냅샷은 로컬 캐시로 계속 동작하지만, 인증이 거부된 텔레메트리 배치는 재전송 없이 폐기됩니다.

### 5.5. PERMISSIVE $\rightarrow$ ENFORCE 전환 절차

관리 서버의 `daram.sdk-auth.mode`(환경 변수로는 `DARAM_SDK_AUTH_MODE`) 기본값은 `PERMISSIVE`입니다. 키 없는 요청은 통과시키되 경고 로그와 집계를 남기므로, 운영 중인 서비스를 끊지 않고 다음 순서로 전환합니다.

1. Management API를 `PERMISSIVE`로 배포합니다(Flyway V8 적용). 키를 보낸 요청은 이 모드에서도 엄격히 검증됩니다.
2. `SUPER_ADMIN`이 서비스별 클라이언트를 등록합니다. 현재 운영 배포는 모두 DEV이므로 `ysg/DEV/ysg-batch`, `ysg/DEV/ysg-batch-households`, `ysg/DEV/ysg-batch-station-price`, `sample-service/DEV/sample-receiver-service` 4개입니다. PROD 클라이언트는 PROD 배포가 생길 때 등록합니다.
3. 각 서비스의 Secret에 `DARAM_SDK_CLIENT_KEY`를 넣고 새 SDK 버전으로 재배포합니다.
4. 같은 패널의 "최근 24시간 키 없는 요청" 표가 24시간 동안 비어 있는지 확인합니다. 남아 있으면 해당 프로젝트·환경·인스턴스의 서비스에 키가 빠진 것입니다.
5. `daram.sdk-auth.mode=ENFORCE`로 바꿔 재배포합니다. 모드는 설정과 재배포로만 바꾸며 런타임 토글은 없습니다.
6. 키 없는 요청, 잘못된 키(401)가 더 이상 통과하지 않는지 확인합니다. 전환 전 SDK 경로가 열려 있던 기간에 시크릿 refId가 노출됐을 가능성이 있으므로, 운영 시크릿 값 교체 여부를 검토합니다(교체는 운영자가 판단).

### 5.6. 관리 API CORS 허용 출처

관리 API는 세션 쿠키로 인증하므로 CORS를 정확히 일치하는 출처 목록(`daram.security.cors.allowed-origins`)으로만 허용합니다. 와일드카드(`*`)는 무시됩니다.

- **로컬 개발:** 기본값 `http://localhost:3000`(Vite 개발 서버)만 허용합니다. 다른 포트로 UI를 띄우면 `application.yml`에 출처를 추가하세요.
- **k8s(lab):** 기본값이 비어 있어 교차 출처 요청을 모두 거부합니다. 운영 UI는 API와 같은 출처라 설정이 필요 없습니다. 다른 출처의 화면에서 호출해야 할 때만 `DARAM_CORS_ALLOWED_ORIGINS`에 쉼표로 구분해 넣습니다(예: `https://admin.example.com,https://ops.example.com`).
- **증상:** 브라우저 콘솔의 CORS 오류와 함께 403(`Invalid CORS request`)이 나오면 화면의 출처가 목록에 없는 것입니다.

---

### 5.7. 설정 경계와 정책 선언

환경별 값(`daram.sdk.env-type`, `management-url`, `client-key`)은 환경 변수 등 외부에서 주입하고, 운영 중 바뀌는 정책은 `DaramPolicy`로 선언해 `SystemPolicyClient.get(policy)`로 읽습니다. 값을 어디에 둘지의 기준, 모드(OFF/WARN/STRICT), 기동 요약 로그 읽는 법은 [05. 설정 경계 기준](file:///Users/jes/workspace/daram-admin/docs/05-configuration-boundary.md)에 있습니다. 예시는 sample-receiver의 [ReceiverPolicies.java](file:///Users/jes/workspace/daram-admin/sample-receiver-service/src/main/java/com/example/receiver/config/ReceiverPolicies.java)입니다.

---

## 6. 로컬 개발 DB(`H2`) 관련 팁
- DB 파일 위치: `./data/daramdb.mv.db` (`.gitignore` 대상)
- 초기 상태로 완전히 리셋하고 싶다면 `8080` 프로세스를 중지한 뒤 `./data/daramdb*` 파일을 삭제하고 다시 기동하면 Flyway `V1~V10`과 `DataInitializer`가 깨끗하게 재실행됩니다.
- **참고:** `admin` 계정의 비밀번호가 5회 실패로 잠기고 다른 `SUPER_ADMIN` 계정이 없을 때는, 로컬 H2 DB를 리셋하거나 H2 `AUTO_SERVER=TRUE` 연결로 `users` 테이블의 `status='ACTIVE', failed_login_attempts=0` 복구가 필요합니다.
