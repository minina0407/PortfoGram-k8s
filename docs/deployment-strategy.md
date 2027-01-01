# 배포 전략 — PortfoGram 멀티 워크로드 구성

## 개요

포트폴리오 API는 새 버전의 오류율과 응답 시간을 확인한 뒤 트래픽을 전환합니다. 인증 서비스는 요청을 처리 중인 Pod가 종료될 시간을 확보하며 순차 교체합니다. 통계 배치는 정해진 시각에 한 번 실행하고 종료합니다.

## 워크로드 구조

```text
PortfoGram-k8s/              # app repo (Gradle multi-module)
├── common/                  # 공유 라이브러리 (auth, security, redis, entity, exception)
├── portfogram-api/          # 포트폴리오/댓글/이미지 HTTP API
├── portfogram-auth/         # 인증/사용자 관리 HTTP API (Stateless JWT)
└── portfogram-batch/        # 통계 집계 배치 (Kubernetes CronJob)
```

## 배포 전략 매핑

| 워크로드 | 전략 | 도구 / 설정 | 선택 이유 |
|---|---|---|---|
| `portfogram-api` | **Blue-Green + 자동 분석** | Argo Rollouts + `AnalysisTemplate` | 사용자가 직접 접근하는 핵심 API → `previewService` 검증 및 Prometheus(5xx·p95) 기준 통과 후 전환, 문제 시 즉시 롤백 |
| `portfogram-auth` | **RollingUpdate + Graceful Shutdown** | Kubernetes `Deployment` (`maxSurge: 1`, `maxUnavailable: 0`) | JWT 무상태 인증 서비스 → 빠른 순차 교체 + `preStop`/graceful 종료로 요청 유실 방지 |
| `portfogram-batch` | **Kubernetes `CronJob`** | `batch/v1` `CronJob` (`concurrencyPolicy: Forbid`) | 상시 실행 불필요 → 정시 실행, 중복 실행 방지, `activeDeadlineSeconds`로 지연 작업 제한 |

## Spring Batch 6 MySQL 전환

배치 프로세스의 `MySqlBatchSchema`는 Job 실행 전에 MySQL 세션 잠금(`portfogram.batch.schema`, 최대 15초)을 얻고 현재 테이블을 확인합니다. 스키마 생성과 전환에는 실행 JAR에 포함된 Spring Batch 공식 SQL을 사용합니다.

| 현재 상태 | 동작 |
| --- | --- |
| `BATCH_` 테이블 없음 | `schema-mysql.sql`로 배치 메타데이터만 생성합니다. 업무 테이블은 별도로 준비합니다. |
| Batch 5 | 완료 또는 포기 처리 여부와 다음 ID의 충돌 가능성을 확인한 뒤 `BATCH_JOB_SEQ`를 `BATCH_JOB_INSTANCE_SEQ`로 변경합니다. 기존 행과 실행 이력을 유지합니다. |
| Batch 6 | 추가 DDL 없이 실행합니다. |
| 일부 테이블 누락, 양쪽 시퀀스 공존, 미해결 Batch 5 실행, 잘못된 기존 시퀀스 | 전환과 집계를 중단하고 0이 아닌 종료 코드를 반환합니다. 원인을 해결한 후 재실행합니다. |

전환 전에는 기존 CronJob과 수동 실행을 멈추고 DB를 백업합니다. 세션 잠금은 이전 버전의 실행을 막지 않습니다. [Spring Batch 6 마이그레이션 가이드](https://github.com/spring-projects/spring-batch/wiki/Spring-Batch-6.0-Migration-Guide#database-schema-changes)에 따라 미완료 작업은 Batch 5에서 재실행해 완료하거나 포기(`ABANDONED`) 처리합니다.

일반 배치 계정에 DDL 권한이 없다면 최초 배포 전에 일회성 계정으로 배치 이미지에 `--spring.batch.job.enabled=false`를 전달합니다. 동일한 DB와 필수 환경 변수를 사용하면 스키마만 준비하고 집계 없이 종료합니다. [MySQL 테이블 이름 변경](https://dev.mysql.com/doc/refman/8.4/en/rename-table.html)에는 원본의 `ALTER`·`DROP`과 대상의 `CREATE`·`INSERT` 권한이 필요합니다. 테이블별 권한은 새 이름으로 이전되지 않으므로 일반 계정의 접근 권한도 확인합니다.

`./gradlew :portfogram-batch:bootJar` 후 `bash portfogram-batch/scripts/verify-mysql-migration.sh`를 실행하면 임시 MySQL 8.4 컨테이너에서 신규 생성, 전환 차단, 이력 보존과 DML 계정 재실행을 검증합니다.

## 보안 및 CI/CD 기준

- 모든 비밀값(DB, Redis, JWT, Slack Webhook)은 환경 변수로 주입하며, 클러스터에서는 External Secrets Operator(AWS Secrets Manager + IRSA)로 동기화합니다.
- 모든 `Dockerfile`은 빌드 인자 비밀값을 제거하고 non-root(`UID 1000`) 및 `eclipse-temurin:17-jre-jammy` 기반으로 실행합니다.
- GitHub Actions는 `test` Job 통과 후 Docker 이미지를 빌드하고, **Trivy(`CRITICAL,HIGH`)** 스캔을 통과한 불변 SHA 태그만 push합니다.
