# PortfoGram-k8s

PortfoGram은 Spring Boot 3.2와 Java 17로 만든 개발자 포트폴리오 공유 플랫폼입니다. API, 인증, 통계 배치 세 서비스를 별도로 빌드하고 배포합니다.

## 모듈 구성

- `common`: JWT 인증·인가(`SecurityConfig`), Redis(Standalone / Sentinel 지원), 공용 엔티티·예외 처리
- `portfogram-api`: 포트폴리오·댓글·답글·이미지 API (Argo Rollouts Blue-Green + `AnalysisTemplate`)
- `portfogram-auth`: 로그인·토큰 재발급·회원 관리 API (RollingUpdate + Graceful Shutdown)
- `portfogram-batch`: 통계 집계 배치 (Kubernetes `CronJob`)

## 로컬 실행 및 테스트

```bash
# 로컬 설정 예시 복사 (Git 커밋 금지)
cp portfogram-api/src/main/resources/application-local.properties.example \
   portfogram-api/src/main/resources/application-local.properties

# 전체 단위 테스트
./gradlew test
```

## 보안 & 배포 원칙

- 코드/설정 파일에 비밀번호, JWT 키, 공인 DB IP를 하드코딩하지 않고 환경 변수로만 주입합니다.
- `SecurityConfig`는 공개 인증·조회 경로와 Actuator 헬스/메트릭만 허용하고, 변경·개인 API는 JWT 인증을 요구합니다.
- CORS는 `APP_CORS_ALLOWED_ORIGINS` 허용 목록만 받으며 와일드카드(`*`)와 `allowCredentials(true)` 조합을 차단합니다.
- 컨테이너 이미지는 non-root(`1000:1000`)로 실행되며 GitHub Actions에서 단위 테스트 → Trivy 스캔을 통과한 `${github.sha}` 태그만 배포됩니다.
- 배포 전략 상세: [`docs/deployment-strategy.md`](./docs/deployment-strategy.md)
