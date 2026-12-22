#!/usr/bin/env bash
# api.1kift.com의 Let's Encrypt 인증서를 처음 한 번 발급한다. 갱신은 certbot 컨테이너가 자동으로 한다.
# 실행하기 전에: 도메인이 이 서버의 IP를 가리키고, 보안 그룹에서 80 포트가 열려 있어야 한다.
# 실행하면 Let's Encrypt 이용 약관(https://letsencrypt.org/repository/)에 동의하는 것이다.
# 사용법: bash init-cert.sh            (연습: bash init-cert.sh --dry-run)
set -euo pipefail
cd "$(dirname "$0")"

# 아직 nginx가 없으므로 certbot이 80 포트를 직접 열어 확인받는다. 끝나면 실패해도 nginx를 다시 켠다.
docker compose stop nginx
trap 'docker compose up -d --no-deps nginx certbot' EXIT

docker compose run --rm --no-deps -p 80:80 --entrypoint certbot certbot \
  certonly --standalone -d api.1kift.com \
  --agree-tos --register-unsafely-without-email --non-interactive --keep-until-expiring "$@"
