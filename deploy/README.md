# 배포 (CD)

`main`에 머지되면 서버 이미지가 새로 만들어지고, 서버가 그 이미지를 받아 자동으로 다시 뜹니다.

```
main에 머지 → CI(빌드+테스트) 통과 → CD: 이미지 2개를 GHCR에 올림 (latest, 커밋 SHA 태그)
                                              ↓
                       서버의 updater가 1분마다 확인 → 바뀐 서버만 새 이미지로 다시 띄움
```

| 파일 | 역할 |
|---|---|
| `.github/workflows/cd.yml` | `main`의 CI가 통과하면 jar를 만들고 이미지를 GHCR에 올린다 |
| `server-api/Dockerfile`, `server-chat/Dockerfile` | jar를 담는 이미지 |
| `server-*/src/main/resources/application-prod.yaml` | 운영 프로필. DB·Redis·JWT 키를 환경 변수로 받는다 |
| `deploy/compose.yaml` | 서버 2개 + MySQL + Redis + updater |
| `deploy/.env.example` | 서버에 둘 비밀 값의 예시 |

<br>

## 1. 처음 한 번: 서버(또는 내 PC) 준비

> Docker가 필요합니다. 이 폴더(`deploy/`)만 있으면 되고, 소스 코드나 JDK는 필요 없습니다.

```bash
cd deploy
cp .env.example .env
# .env를 열어 DB_ROOT_PASSWORD, DB_PASSWORD, JWT_SECRET_KEY를 채운다
# JWT_SECRET_KEY 만들기: openssl rand -base64 32
docker compose up -d
```

- server-api는 `8080`, server-chat은 `8081`에서 열립니다. 로컬에서 `bootRun`으로 띄운 서버와 겹치면 `.env`의 `API_PORT`, `CHAT_PORT`를 바꿉니다.
- MySQL과 Redis는 밖으로 포트를 열지 않습니다. 데이터는 Docker 볼륨(`kift_mysql-data`, `kift_redis-data`)에 남아 재시작해도 유지됩니다.
- 처음 켤 때 server-chat이 한 번 실패하고 다시 뜹니다. server-api가 테이블을 만들기 전에 검사(`validate`)하기 때문이며, `restart: unless-stopped`로 곧 정상이 됩니다.
- 운영 프로필에서는 개발용 계정(`user1`, `admin1`)을 만들지 않습니다. 회원가입으로 계정을 만듭니다.

### GHCR 패키지 공개

updater는 로그인 없이 이미지를 받습니다. CD가 처음 돈 뒤 GitHub 조직의 **Packages**에서 `kift-server-api`, `kift-server-chat`을 열고 **Package settings → Change visibility → Public**으로 바꿔 주세요. 비공개로 두면 `docker compose pull`이 실패합니다.

<br>

## 2. 배포

`develop` → `main` PR을 머지하면 끝입니다. 진행 상황은 GitHub **Actions** 탭의 CI → CD 순서로 볼 수 있습니다.

- 수동 배포: Actions → CD → **Run workflow** (`main`만 허용)
- 배포 확인: `docker compose ps`, `docker compose logs -f server-api`

<br>

## 3. 롤백

이미지는 커밋 SHA 태그로도 올라갑니다. `.env`에 이전 버전의 SHA를 넣고 다시 띄웁니다.

```bash
# .env
IMAGE_TAG=<이전 커밋 SHA 40자리>

docker compose up -d server-api server-chat
```

다시 최신을 따라가려면 `IMAGE_TAG` 줄을 지우고 같은 명령을 실행합니다.

<br>

## 4. 알아둘 점

- **스키마**: 운영은 `ddl-auto: update`입니다. 테이블·컬럼 추가는 반영되지만, 컬럼 삭제나 이름 변경은 반영되지 않습니다. 이런 변경이 생기면 Flyway 같은 스키마 관리 도구를 들이는 것을 권합니다.
- **재고 방식**: 운영은 `conditional-update`로 초과 판매를 막습니다. `.env`의 `ORDER_STOCK_STRATEGY`로 바꿀 수 있습니다.
- **updater**: `docker.sock`을 받아 Docker를 직접 다룹니다. 이 compose 안의 서버 2개만 갱신합니다.
- **서버를 구하면**: updater를 지우고, `cd.yml` 끝에 SSH로 접속해 `docker compose pull && docker compose up -d`를 실행하는 단계를 붙이면 배포가 즉시 반영됩니다.
