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

## Spring Batch 6 배포 전 확인

기존 MySQL에 Spring Batch 5 실행 이력이 있으면 먼저 실패한 작업을 재실행해 완료하거나 중단 처리합니다. Batch 6에서는 이전 버전의 실패 작업을 이어서 실행할 수 없습니다.

배치 실행이 멈춘 상태에서 [Spring Batch 6 마이그레이션 가이드](https://github.com/spring-projects/spring-batch/wiki/Spring-Batch-6.0-Migration-Guide#database-schema-changes)에 따라 시퀀스 테이블 이름을 `BATCH_JOB_SEQ`에서 `BATCH_JOB_INSTANCE_SEQ`로 변경합니다. 신규 DB는 Batch 6의 `schema-mysql.sql`을 사용합니다.

## 보안 및 CI/CD 기준

- 모든 비밀값(DB, Redis, JWT, Slack Webhook)은 환경 변수로 주입하며, 클러스터에서는 External Secrets Operator(AWS Secrets Manager + IRSA)로 동기화합니다.
- 모든 `Dockerfile`은 빌드 인자 비밀값을 제거하고 non-root(`UID 1000`) 및 `eclipse-temurin:17-jre-jammy` 기반으로 실행합니다.
- GitHub Actions는 `test` Job 통과 후 Docker 이미지를 빌드하고, **Trivy(`CRITICAL,HIGH`)** 스캔을 통과한 불변 SHA 태그만 push합니다.
