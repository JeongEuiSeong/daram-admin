# 아파트 실거래가 배치 서비스 인계 문서 (HANDOVER_APT_BATCH.md)

> 작성일: 2026-12-04  
> 목적: 다른 세션에서 **공공데이터포털 아파트 실거래가 수집 배치 서비스**를 새 Private 레포로 생성하고 k3s + Daram Platform + GitOps CI/CD에 연동하기 위한 컨텍스트 인계 문서

---

## 1. 다음 세션 시작용 프롬프트 (복사해서 사용)

새 세션을 열었을 때 아래 문구를 그대로 붙여넣으세요:

```markdown
/Users/jes/workspace/daram-admin/HANDOVER_APT_BATCH.md 를 읽고 현재 클러스터/GitOps 인프라 상태와 확정된 설계를 파악한 뒤, Step 1부터 순서대로 진행해줘.
```

---

## 2. 확정된 요구사항 (사용자 결정 완료)

1. **저장소:** 별도 Private GitHub 레포 생성 (예: `JeongEuiSeong/apt-trade-batch`, 로컬 `/Users/jes/workspace/apt-trade-batch`)
2. **API 인증키:** 아직 미발급 상태 → 먼저 공공데이터포털과 동일한 XML 스펙의 **샘플(Mock) 데이터 모드로 전체 파이프라인 구현·검증** 후, 추후 키 발급 시 Secret 교체만으로 `live` 전환 가능하게 설계
3. **수집 범위 & 주기:** **전국 시군구(`LAWD_CD`)** 대상, **매일 새벽 3시** (`0 0 3 * * *`)
4. **DB 분리 원칙:** 기존 `postgres-0` 인스턴스 내에 `daram_admin`과 완전히 격리된 **전용 DB(`apt_trade`) + 최소 권한 전용 계정(`apt_user`)** 생성

---

## 3. 현재 구축 완료된 인프라 & 환경 컨텍스트

### 3.1 k3s 클러스터 (`KUBECONFIG=~/.kube/k3s-config`)
- **노드 (Ubuntu 26.04.1 LTS, ARM64 `linux/arm64`, v1.37.2+k3s1):**
  - `node01` (`192.168.64.101`): `control-plane` + `postgres-0` (`postgres:17`)
  - `node02` (`192.168.64.102`): `worker` + `daram-admin-ui`
  - `node03` (`192.168.64.103`): `worker` + `daram-management-api`
- **외부 접속 (Traefik Gateway API):**
  - Daram Admin UI/API: `http://192.168.64.101` (UI: `/`, API: `/api`, Actuator: `/actuator`)
  - ArgoCD UI: `http://argocd.192.168.64.101.nip.io`
- **Ubuntu AppArmor 주의사항 (필수):**
  - 모든 신규 Deployment 컨테이너 `securityContext`에 **`appArmorProfile: { type: Unconfined }`** + Non-root(`runAsNonRoot: true`, `runAsUser: 1000`) 필수 적용.

### 3.2 PostgreSQL (`postgres-0`, `lab` 네임스페이스)
- 클러스터 내부 주소: `postgres.lab:5432` (관리자 계정: `app`)
- `daram-management-api`는 이미 전용 DB `daram_admin` / 전용 계정 `daram_user`로 분리 완료 (`appdb`는 초기 연습용).

### 3.3 GitOps & CI/CD 기존 구성 (참고 패턴)
- **GitOps SSOT 레포:** `JeongEuiSeong/daram-gitops` (`/Users/jes/workspace/daram-gitops`)
  - 구조: `apps/<app>/base` + `apps/<app>/overlays/lab/kustomization.yaml`
  - ArgoCD `Application/daram-admin`이 `Synced / Healthy` 상태로 자동 배포 중
- **맥 로컬 빌드 제약:** Docker/OrbStack/Colima 미설치 → Spring Boot 백엔드는 **Maven Jib (`jib-maven-plugin:3.5.2`) + `linux/arm64` + Private GHCR** 사용
- **GitHub Actions CI/CD 패턴:** `/Users/jes/workspace/daram-admin/.github/workflows/ci-cd.yml` 참고
  - `main` Push 시 `mvn test` → Jib `linux/arm64` GHCR Push(`sha-<7자리>`) → `GITOPS_TOKEN`으로 `daram-gitops` Kustomize `newTag` 자동 커밋 → ArgoCD 자동 롤아웃
  - `mvn`은 맥 경로가 고정된 `./mvnw` 대신 CI 러너 기본 `mvn` 사용 (로컬 맥에서는 `JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home` 사용)

---

## 4. 공공데이터포털 API 설계 (확정)

- **서비스명:** 국토교통부_아파트매매 실거래가 상세 자료 (`RTMSDataSvcAptTradeDev`)
- **엔드포인트:** `https://apis.data.go.kr/1613000/RTMSDataSvcAptTradeDev/getRTMSDataSvcAptTradeDev`
- **요청 파라미터:** `serviceKey`, `LAWD_CD` (시군구 5자리), `DEAL_YMD` (`YYYYMM`), `pageNo`, `numOfRows` (`1000`)
- **응답 포맷:** XML (`Jackson XmlMapper` 등으로 파싱)
- **주요 응답 필드 (`<item>`):** `aptSeq`, `aptNm`, `sggCd`, `umdNm`, `jibun`, `roadNm`, `buildYear`, `aptDong`, `dealYear`, `dealMonth`, `dealDay`, `excluUseAr`, `floor`, `dealAmount`, `dealingGbn`, `cdealType`, `cdealDay`
- **전략 패턴 (`AptTradeClient`):**
  - `apt.api.mode=mock` (기본): 실제 API와 동일한 XML 스펙 샘플 응답 반환 → DB 적재까지 E2E 검증
  - `apt.api.mode=live`: 공공데이터포털 `APT_API_SERVICE_KEY` Secret 주입 시 실 API 호출 + `Resilience4j` RateLimiter/Retry 적용 (일일 트래픽 한도 고려)

---

## 5. 전용 PostgreSQL DB & 테이블 설계 (확정)

### 5.1 DB 및 계정 분리 (`postgres-0`)
- **DB:** `apt_trade` (`OWNER apt_user`, `REVOKE ALL ON DATABASE apt_trade FROM PUBLIC`)
- **계정:** `apt_user` (`NOSUPERUSER NOCREATEDB NOCREATEROLE`)
- **JDBC URL:** `jdbc:postgresql://postgres.lab:5432/apt_trade`

### 5.2 테이블 3종 (Flyway 마이그레이션)
1. **`lawd_codes` (전국 시군구 5자리 코드 마스터)**
   - `lawd_cd` (`VARCHAR(5) PK`), `sido_nm`, `sgg_nm`, `enabled` (`BOOLEAN`), `created_at`
   - 전국 ~250여 개 시군구 5자리 코드 시드 (샘플 테스트 시 일부만/또는 전체 `enabled` 제어)
2. **`apt_trade_records` (실거래가 데이터)**
   - `id` (`BIGSERIAL PK`), **`trade_fingerprint` (`VARCHAR(64) NOT NULL UNIQUE`)**
   - 공공데이터 API에 건별 PK가 없으므로 `(sgg_cd, umd_nm, jibun, apt_nm, exclu_use_ar, deal_year, deal_month, deal_day, floor, deal_amount_man, dealing_gbn, apt_dong)` 조합의 SHA-256 해시로 `ON CONFLICT (trade_fingerprint) DO UPDATE` 멱등 Upsert (계약 해제 `cdeal_type`/`cdeal_day` 갱신 반영)
   - 주요 컬럼: `lawd_cd`, `sgg_cd`, `umd_nm`, `jibun`, `road_nm`, `apt_seq`, `apt_nm`, `build_year`, `apt_dong`, `deal_year`, `deal_month`, `deal_day`, `deal_date` (`DATE`), `exclu_use_ar` (`NUMERIC(10,4)`), `floor` (`INT`), `deal_amount_man` (`BIGINT`), `dealing_gbn`, `cdeal_type`, `cdeal_day`, `source_deal_ym`, `created_at`, `updated_at`
   - 인덱스: `(lawd_cd, deal_date DESC)`, `(apt_nm, deal_date DESC)`, `(deal_year, deal_month)`
3. **`apt_crawl_logs` (지역×년월 수집 실행 이력)**
   - `id` (`BIGSERIAL PK`), `execution_id`, `lawd_cd`, `deal_ym`, `status` (`SUCCESS`/`FAILED`), `fetched_count`, `upserted_count`, `error_message`, `started_at`, `finished_at`

---

## 6. Daram SDK 배치 연동 & 구현 시 주의사항

1. **`@DaramBatchJob` 사용법 (참고: `SampleBatchJobs.java`, `DaramSdkProperties.java`):**
   - `@DaramBatchJob(key = "apt-trade-daily-sync")` 메서드에 `DaramBatchContext ctx` 인자 수신
   - 루프 내 `ctx.isStopRequested()` 확인 시 `ctx.markStopped()`로 안전 중단(Graceful Stop) 지원
   - 성공/실패 카운트: `ctx.incrementSuccess()`, `ctx.incrementFail()`
   - 파라미터 오버라이드 지원: `ctx.getParam("dealYm", ...)` 등으로 수동 실행 시 특정 월 지정 가능하게 구현
   - **주의 (Non-root 컨테이너):** `DaramSdkProperties`의 `localCacheDir` 기본값이 `${user.home}/.daram`이므로 k8s `application-k8s.yml`에서 **`daram.sdk.local-cache-dir: /tmp/daram`** 로 명시 설정할 것
   - **Control Plane URL:** `daram.sdk.management-url: http://daram-management-api:8080`
2. **Strict DB-First 정책:**
   - `daram_admin` DB의 `batch_jobs` 테이블(또는 Daram Admin UI `/batches` → 배치 등록)에 `job_key = "apt-trade-daily-sync"`, `cron_expression = "0 0 3 * * *"`, `enabled = true`를 등록해야 워커가 스케줄을 인식하고 실행함 (`project_key` / `env_type`을 워커 `daram.sdk.project-key`, `daram.sdk.env-type`과 정확히 일치시킬 것!).
3. **별도 레포(`apt-trade-batch`)에서 `daram-sdk-spring-boot-starter` 의존성 해결:**
   - `daram-sdk-spring-boot-starter`는 Maven Central에 없으므로:
     - **방법 A (간편):** `apt-trade-batch` CI 워크플로우에서 `GITOPS_TOKEN`으로 `JeongEuiSeong/daram-admin`을 체크아웃해 `mvn -pl daram-sdk-spring-boot-starter -am install -DskipTests` 실행 후 `apt-trade-batch` 빌드 (로컬 맥에서는 `daram-admin`에서 동일 명령 1회 실행)
     - **방법 B:** `daram-admin`에서 `daram-common`, `daram-sdk-spring-boot-starter`를 GitHub Packages Maven으로 배포

---

## 7. 다음 세션 작업 순서 (Step-by-Step)

1. **Step 1. DB 준비:** `postgres-0`에 `apt_user` 및 `apt_trade` DB 생성 + k8s Secret (`apt-trade-batch-secret`) 생성
2. **Step 2. Private 레포 & Spring Boot 프로젝트 생성:** `JeongEuiSeong/apt-trade-batch` 생성, Flyway 3개 테이블 + 전국 `lawd_codes` 시드, `AptTradeClient`(Mock/Live XML 파서), 멱등 Upsert Repository, `@DaramBatchJob("apt-trade-daily-sync")`, `jib-maven-plugin` (`linux/arm64`), `application-k8s.yml` 작성
3. **Step 3. Daram Admin 배치 마스터 등록:** `daram_admin` DB `projects` / `batch_jobs`에 `apt-trade-daily-sync` (`0 0 3 * * *`) 등록 (또는 Admin UI에서 등록)
4. **Step 4. GitOps & CI/CD 연결:**
   - `daram-gitops`에 `apps/apt-trade-batch/base` & `overlays/lab` 추가 (`node01` 제외 `nodeAffinity`, `appArmorProfile: Unconfined`, `ghcr-secret`, Actuator probes)
   - `cluster/argocd/application-apt-trade-batch.yaml` 생성 및 적용 (`Synced / Healthy`)
   - `apt-trade-batch`에 `.github/workflows/ci-cd.yml` + `GITOPS_TOKEN` 설정 후 `main` Push로 자동 배포 검증
5. **Step 5. E2E 동작 검증:** Daram Admin 웹 콘솔(`/batches`)에서 `apt-trade-daily-sync` 수동 실행(`RUN`) 트리거 → `apt_trade` DB(`apt_trade_records`, `apt_crawl_logs`) 적재 결과 및 실행 이력 확인
