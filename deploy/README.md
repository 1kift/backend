# 배포 (CD)

`main`에 머지되면 서버 이미지가 새로 만들어지고, GitHub Actions가 EC2에 SSH로 접속해 그 이미지로 서버를 다시 띄웁니다.

```
main에 머지 → CI(빌드+테스트) 통과 → CD publish: 이미지 2개를 GHCR에 올림 (latest, 커밋 SHA 태그)
                                              ↓
              CD deploy: compose.yaml, 스크립트, mysql/, nginx/를 EC2로 복사 → deploy.sh <SHA> → 두 서버가 응답하면 성공
```

| 파일 | 역할 |
|---|---|
| `.github/workflows/cd.yml` | `main`의 CI가 통과하면 이미지를 GHCR에 올리고 EC2에 배포한다 |
| `server-api/Dockerfile`, `server-chat/Dockerfile` | jar를 담는 이미지 |
| `server-*/src/main/resources/application-prod.yaml` | 운영 프로필. DB·Redis·JWT 키를 환경 변수로 받는다 |
| `deploy/compose.yaml` | 서버 2개 + MySQL + Redis + Nginx + certbot |
| `deploy/mysql/init/01-schema.sql` | 테이블을 만드는 SQL. MySQL 볼륨이 비어 있을 때 한 번만 실행된다 |
| `deploy/nginx/conf.d/api.1kift.com.conf` | HTTPS를 받아 두 서버로 나눠 보내는 Nginx 설정 |
| `deploy/nginx/start.sh` | nginx 컨테이너의 시작 명령. 인증서가 생길 때까지 기다린다 |
| `deploy/init-cert.sh` | HTTPS 인증서를 처음 한 번 발급한다 |
| `deploy/deploy.sh` | EC2에서 이미지를 받아 다시 띄우고, 서버가 뜨는지 확인한다. 롤백에도 쓴다 |
| `deploy/.env.example` | EC2에 둘 비밀 값의 예시 |

<br>

## 1. 처음 한 번: EC2 준비

### EC2

- **x86_64** 인스턴스를 씁니다. 이미지를 amd64로만 만들어서 Graviton(ARM, `t4g` 등)에서는 뜨지 않습니다.
- MySQL, Redis, Java 서버 2개가 함께 뜨므로 메모리는 4GB 이상을 권합니다.
- 탄력적 IP를 붙입니다. 없으면 껐다 켤 때 주소가 바뀌어 배포가 실패합니다.
- 보안 그룹 인바운드로 `22`(SSH), `80`(HTTP, 인증서 확인), `443`(HTTPS)을 엽니다. `8080`, `8081`은 HTTPS로 접속되는 것을 확인한 뒤 닫습니다. GitHub Actions의 IP는 계속 바뀌어서 `22`를 내 IP로만 제한하면 배포가 막힙니다. 비밀번호 로그인은 끄고 키로만 접속합니다.
- Docker와 Compose 플러그인을 설치하고, 접속 계정이 `sudo` 없이 `docker`를 쓰게 합니다.

```bash
sudo usermod -aG docker $USER   # 다시 접속하면 적용된다
docker compose version          # 확인
```

### .env

EC2의 `~/kift/.env`에 직접 만듭니다. 배포할 때 이 파일에서 바뀌는 값은 `IMAGE_TAG`뿐입니다.

```bash
mkdir -p ~/kift && cd ~/kift
nano .env        # .env.example의 내용을 붙여 넣고 값을 채운다
chmod 600 .env
```

JWT 키는 `openssl rand -base64 32`로 만듭니다.

### GitHub Secrets

배포 전용 SSH 키를 새로 만들고, 공개 키(`kift-deploy.pub`)를 EC2의 `~/.ssh/authorized_keys`에 한 줄로 추가합니다. 개인 키는 git에 올리지 않습니다.

```bash
ssh-keygen -t ed25519 -f ~/.ssh/kift-deploy -C kift-cd   # 암호(passphrase)는 비워 둔다
```

저장소 **Settings → Secrets and variables → Actions**에 등록합니다.

| 이름 | 값 |
|---|---|
| `EC2_HOST` | 탄력적 IP 또는 도메인 |
| `EC2_USER` | 접속 계정 (Ubuntu는 `ubuntu`, Amazon Linux는 `ec2-user`) |
| `EC2_SSH_KEY` | 개인 키 `kift-deploy` 파일의 내용 전체 |
| `EC2_KNOWN_HOSTS` | `ssh-keyscan -t ed25519 <EC2_HOST>`의 출력. `EC2_HOST`와 같은 주소로 실행한다 |

### GHCR 패키지 공개

EC2는 로그인 없이 이미지를 받습니다. CD가 처음 돈 뒤 GitHub 조직의 **Packages**에서 `kift-server-api`, `kift-server-chat`을 열고 **Package settings → Change visibility → Public**으로 바꿔 주세요. 비공개면 deploy 단계가 이미지를 받다가 실패합니다. 공개로 바꾼 뒤 Actions에서 **Re-run failed jobs**를 누르면 됩니다.

### HTTPS 인증서

`api.1kift.com`이 EC2의 IP를 가리키고 `80`, `443`이 열려 있어야 합니다. 첫 배포가 끝난 뒤 EC2에서 한 번 실행합니다. 실행하면 Let's Encrypt 이용 약관에 동의하게 됩니다.

```bash
bash ~/kift/init-cert.sh --dry-run   # 연습. 실제 발급은 횟수 제한이 있으므로 먼저 확인한다
bash ~/kift/init-cert.sh
curl -i https://api.1kift.com/api/v1/events   # 200이면 정상
```

발급 전에는 nginx가 인증서를 기다리므로 HTTPS로 접속할 수 없습니다. 갱신은 certbot 컨테이너가 자동으로 합니다.

| 요청 경로 | 받는 서버 |
|---|---|
| `/ws/chat`, `/api/v1/chats`, `/api/v1/admin/chats` | server-chat (8081) |
| 그 밖의 모든 경로 | server-api (8080) |

server-chat에 새 경로를 추가하면 `nginx/conf.d/api.1kift.com.conf`에도 추가합니다.

### 알아 둘 동작

- MySQL과 Redis는 밖으로 포트를 열지 않습니다. 데이터는 Docker 볼륨(`kift_mysql-data`, `kift_redis-data`)에 남아 재시작해도 유지됩니다.
- 테이블은 MySQL을 처음 켤 때 `mysql/init/01-schema.sql`이 만듭니다. 볼륨에 이미 데이터가 있으면 실행되지 않습니다.
- 운영 프로필에서는 개발용 계정(`user1`, `admin1`)을 만들지 않습니다. 회원가입으로 만들거나, `mysql/init/02-users.sql`로 처음 켤 때 넣습니다. 이 파일은 관리자 계정이 들어 있어 git에 올리지 않으므로, 첫 배포 전에 EC2의 `~/kift/mysql/init/`에 직접 복사합니다.

<br>

## 2. 배포

`develop` → `main` PR을 머지하면 끝입니다. 진행 상황은 GitHub **Actions** 탭의 CI → CD 순서로 볼 수 있습니다.

- 두 서버가 5분 안에 응답하지 않으면 CD가 실패하고, Actions 로그에 뜨지 않은 서버의 마지막 로그 80줄이 나옵니다. 자동으로 롤백하지는 않습니다.
- 서버를 다시 띄우는 동안 잠깐 접속이 끊깁니다.
- 수동 배포: Actions → CD → **Run workflow** (`main`만 허용)
- EC2에서 확인: `cd ~/kift` 후 `docker compose ps`, `docker compose logs -f server-api`

<br>

## 3. 롤백

EC2에서 이전 커밋의 SHA로 `deploy.sh`를 실행합니다. 이전 SHA는 CD 로그의 `배포: <이전> -> <새 버전>` 줄에 있습니다.

```bash
bash ~/kift/deploy.sh <이전 커밋 SHA 40자리>
```

다음에 `main`에 머지하면 다시 최신 버전이 배포됩니다.

<br>

## 4. 알아둘 점

- **스키마**: 처음에는 `deploy/mysql/init/01-schema.sql`로 테이블을 만들고, 그 뒤에는 `ddl-auto: update`가 바뀐 부분을 반영합니다. 엔티티를 바꾸면 이 SQL도 같이 고칩니다. 테이블·컬럼 추가는 반영되지만, 컬럼 삭제나 이름 변경은 반영되지 않습니다. 이런 변경이 생기면 Flyway 같은 스키마 관리 도구를 들이는 것을 권합니다.
- **재고 방식**: 운영은 낙관적 락 + 재시도(`optimistic` + `optimistic-retry`)로 초과 판매를 막습니다. `.env`의 `ORDER_STOCK_STRATEGY`와 `ORDER_ENTRY`로 바꿀 수 있고, 두 값은 반드시 같이 바꿉니다.
- **디스크**: 배포할 때마다 이미지가 쌓입니다. 부족해지면 EC2에서 `docker image prune -a`로 쓰지 않는 이미지를 지웁니다. 롤백할 이미지는 GHCR에서 다시 받습니다.
