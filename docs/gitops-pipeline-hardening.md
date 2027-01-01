# 모놀리식을 쪼개고 나서 진짜로 터진 문제들 — MSA 전환과 GitOps 파이프라인 트러블슈팅

## 들어가며

API, 인증, 통계 배치 세 서비스에 각각 Blue-Green, Rolling Update, CronJob을 선택한 이유는 [배포 전략 문서](./deployment-strategy.md)에 정리했다.

이 글은 그 결정을 실제로 코드로 옮기고, minikube에 올려서 검증하고, GitOps 파이프라인까지 완성해가는 과정에서 만난 **진짜 문제들**을 다룬다. 설계 문서에는 안 나오는, "돌려봤더니 터진" 이야기들이다.

작업은 크게 4개의 PR로 나뉘었다.

1. `feat/msa-service-split` — 모놀리식을 API, 인증, 통계 배치로 분리
2. `feat/service-split-manifests` — manifest repo 정리, 공유 리소스 충돌 해결
3. `feat/simplify-ci-image-updater` — CI 워크플로우 단순화
4. `feat/argocd-image-updater` — ArgoCD Image Updater 도입

---

## 1. 서비스를 쪼개고 나니 컴파일이 안 됐다

Gradle 멀티모듈로 `common`(공유 라이브러리) + `portfogram-{api,auth,batch}` 구조로 나눈 뒤, 제일 먼저 한 일은 **그냥 빌드가 되는지** 확인하는 거였다. `./gradlew compileJava`부터 돌렸는데, 바로 에러가 났다.

```
error: package com.api.localportfogram.portfolio.entity does not exist
import com.api.localportfogram.portfolio.entity.PortfolioImageEntity;
```

`common` 모듈의 `ImageEntity`가 `portfogram-api`에만 있는 `PortfolioImageEntity`를 참조하고 있었다. 의존성 방향이 거꾸로였던 거다 — `common`은 모든 서비스가 의존하는 공유 라이브러리인데, 정작 특정 서비스(`portfogram-api`)의 엔티티를 알고 있으면 안 된다.

들여다보니 이건 애초에 불필요한 참조였다. `ImageEntity.portfolioImage` 필드는 `@OneToOne(mappedBy = "image")`로 선언된 **역방향(inverse) 연관관계**였고, 실제 FK를 소유한 쪽은 `portfogram-api`의 `PortfolioImageEntity.image`(`@JoinColumn`)였다. 즉 이 필드는 DB 매핑에 필수가 아니라 단순 객체 그래프 탐색용 편의 필드였고, 코드 전체를 grep해봐도 아무도 `getPortfolioImage()`를 호출하지 않았다. 그냥 지웠다.

```java
// common/.../ImageEntity.java
- import com.api.localportfogram.portfolio.entity.PortfolioImageEntity;
- @OneToOne(mappedBy = "image", fetch = FetchType.LAZY)
- private PortfolioImageEntity portfolioImage;
```

컴파일은 통과했지만, 여기서 배운 건: **모듈을 나눌 때 "누가 누굴 참조하는지"는 컴파일러가 강제로 확인시켜준다.** 모놀리식일 때는 같은 패키지 트리 안에 있어서 이런 역방향 의존이 눈에 안 띄었을 뿐이다.

---

## 2. 두 Application이 같은 리소스를 관리하려 했다

`portfogram-api`와 `portfogram-auth`는 같은 Helm 차트에 서로 다른 values 파일을 사용한다. `portfogram-batch`는 Kustomize로 CronJob을 구성한다. 처음에는 공용 Helm 차트에 네임스페이스, 데이터베이스 접속 정보, Redis ExternalName Service까지 들어 있었다.

결과: `portfogram-api` Application이 `portfogram` Namespace를 만들면, `portfogram-auth` Application도 자기가 "이 리소스는 내가 관리하는 것"이라고 주장한다. ArgoCD 입장에서는 같은 리소스를 두 개의 `selfHeal: true` Application이 동시에 소유하려는 상황 — SharedResourceWarning이 뜨고, 어느 한쪽이 sync될 때마다 다른 쪽 상태가 흔들릴 수 있는 구조였다.

해결은 "공유되는 것과 서비스 고유의 것을 분리"하는 것. `Namespace`/`Secret`/`redis` alias를 별도의 `portfogram-shared`라는 Application으로 빼고, 서비스 Application들보다 먼저 적용되도록 sync-wave를 줬다.

```yaml
# argocd/applications/portfogram-shared.yaml
metadata:
  annotations:
    argocd.argoproj.io/sync-wave: "-1"   # 서비스 Application(wave 0)보다 먼저 sync
```

이건 사실 이 프로젝트에 이미 있던 관례를 그대로 따른 것이다 — `app-of-apps.yaml`에서도 `bootstrap`(wave 0) → `portfogram`(wave 2) 순서로 sync-wave를 쓰고 있었다. 같은 패턴을 한 단계 더 세분화한 셈이다.

---

## 3. Redis 매니페스트에 숨어있던 버그 두 개

이 김에 Redis 쪽도 들여다봤는데, 실제로 동작하지 않는 부분이 두 곳 있었다.

- `apps/redis/base/namespace-redis.yaml`이 **빈 파일**이었다. kustomize가 `redis` Namespace를 아예 안 만들고 있었던 것 — 지금까지는 다른 방식으로 Namespace가 이미 존재해서 안 드러났을 뿐이다.
- `redis-deployment.yaml`에 `requirepass` 설정이 없었다. 반면 모든 서비스의 `application.properties`는 `spring.data.redis.password=redis`를 기대하고 있었다 — 즉 앱은 항상 AUTH를 시도하는데 Redis 서버는 비밀번호가 아예 설정되어 있지 않은 상태. 지금까지 실제로 붙여본 적이 없어서 안 드러난 불일치였다.

```yaml
containers:
  - name: redis
    image: redis:latest
    command: ["redis-server", "--requirepass", "redis"]
```

추가로 `storageClassName: gp2`가 base에 하드코딩되어 있었는데, `gp2`는 AWS EBS 전용 StorageClass라 minikube는 물론 실제 배포 대상으로 보이는 클러스터(AWS가 아님)에서도 애초에 매칭될 수 없는 값이었다. `overlays/dev`에서 `standard`로 오버라이드하도록 패치를 추가했다.

---

## 4. 여러 CI 작업이 같은 브랜치에서 충돌했다

여기까지 로컬(minikube) 검증을 마치고 실제로 GitHub에 push → PR → merge 흐름을 태웠다. 그런데 merge 직후 `portfogram-api`, `portfogram-auth` 두 워크플로우가 나란히 실패했다.

```
! [remote rejected] main -> main (cannot lock ref 'refs/heads/main':
  is at 30fcfff... but expected 8b32f15...)
```

공통 모듈이 바뀌면 서비스별 워크플로가 동시에 실행됐다. 각 작업은 서로 다른 이미지 태그를 갱신했지만 변경을 기록하는 대상은 모두 `portfogram-manifest`의 `main` 브랜치였다. 한 작업이 먼저 브랜치를 갱신하면 이전 상태를 기준으로 작업한 다른 CI의 요청은 거절됐다.

### 어떻게 고칠까 — 세 가지 선택지

- **retry + rebase**: 제일 간단하지만, 경합이 "일어난 뒤에" 재시도로 무마하는 방식이다. 여러 작업이 같은 브랜치를 동시에 갱신하는 구조는 그대로 남는다.
- **GitHub Actions `concurrency` 그룹**: 서비스별 워크플로우가 같은 concurrency group을 공유하게 해서 manifest push 시점을 큐잉시키는 방법. 경합 자체를 없앨 수 있고 변경 범위도 작다.
- **ArgoCD Image Updater로 writer를 하나로 통합**: CI는 Docker Hub에 이미지만 push하고, manifest repo에 커밋하는 건 오직 Image Updater 컨트롤러 하나만 담당하게 만드는 방법. 구조적으로 "여러 CI가 동시에 같은 저장소에 쓴다"는 상황 자체가 사라진다.

세 번째(Image Updater)를 선택했다. concurrency 그룹도 문제를 없애긴 하지만 여전히 "CI가 GitOps 저장소에 직접 쓴다"는 설계는 남는다. 반면 Image Updater를 쓰면 CI의 책임은 "이미지를 빌드해서 레지스트리에 올린다"로 끝나고, "레지스트리를 보고 매니페스트를 갱신한다"는 완전히 별개의 단일 컨트롤러가 전담한다 — CI와 GitOps 저장소 사이의 결합을 아예 끊어내는 접근이라 더 GitOps스럽다고 판단했다.

```yaml
# .github/workflows/portfogram-api.yml (이후)
# manifest repo 업데이트는 ArgoCD Image Updater가 담당함 (CI가 직접 git push하지 않음)
jobs:
  build-and-push:
    steps:
      - uses: actions/checkout@v3
      - uses: docker/setup-buildx-action@v3
      - uses: docker/login-action@v3
        with: { username: ..., password: ... }
      - uses: docker/build-push-action@v5
        with:
          tags: minimeisme/portfogram-api:${{ github.sha }}
```

manifest repo를 체크아웃하고, sed로 태그를 바꾸고, commit+push하던 스텝이 통째로 사라졌다. CI가 할 일이 줄어든 만큼, 그 책임을 넘겨받은 Image Updater가 제대로 동작하는지는 별도로 검증해야 하는 부분이고, 이 글을 쓰는 시점에도 실제 클러스터에서 write-back 흐름을 끝까지 확인하는 중이다.

---

## 5. 직접 push 대신 PR을 쓰기로 한 이유

작업 중간에 "그냥 바로 push하는 게 낫지 않나"라고 판단할 뻔한 순간이 있었는데, 다시 생각해보니 이번 변경은 각 repo에서 **기존 코드/매니페스트를 통째로 갈아엎는 수준**이었다 (API·인증·통계 배치 분리, chart 템플릿 구조 변경 등). 이런 규모의 diff를 리뷰 없이 `main`에 바로 얹는 건, 정작 우리가 만들고 있는 "안전한 배포 파이프라인"이라는 목표와 반대되는 선택이다. 그래서 브랜치를 따로 파서 PR로 올리고, 리뷰 후 merge하는 흐름으로 전환했다.

---

## 요약

| PR | 내용 | 실제로 터진 문제 |
|---|---|---|
| `feat/msa-service-split` | API·인증·통계 배치 분리 | `common`에서 API 모듈의 엔티티를 역참조해 컴파일 실패 |
| `feat/service-split-manifests` | 공유 매니페스트 분리 | 리소스 소유권 충돌, Redis 인증과 네임스페이스 설정 누락 |
| `feat/simplify-ci-image-updater` | CI에서 manifest push 로직 제거 | — |
| `feat/argocd-image-updater` | Image Updater 도입 | 여러 CI 작업이 같은 브랜치를 갱신하며 충돌 |

설계 문서(`deployment-strategy.md`)에서 정한 "서비스마다 다른 배포 전략"이라는 방향 자체는 바뀌지 않았다. 다만 그 방향을 실제로 돌아가는 파이프라인으로 만드는 과정에서 예상 못 한 문제들 — 대부분 "나눈 결과로 새로 생긴 경계 문제"였다 — 을 하나씩 만나고 고쳤다. 다음 단계는 Image Updater의 write-back이 실제로 동작하는 걸 끝까지 확인하고, 이후 `cert-manager`/`ingress-nginx`/`argo-rollouts` 같은 나머지 bootstrap 컴포넌트까지 포함한 전체 GitOps 전환이다.
