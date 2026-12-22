#!/usr/bin/env bash
# 지정한 커밋의 이미지로 서버를 다시 띄우고, 두 서버가 응답할 때까지 확인한다.
# CD(.github/workflows/cd.yml)가 SSH로 실행한다. 롤백할 때는 EC2에서 직접 실행한다.
# 사용법: bash deploy.sh <커밋 SHA 40자리>
set -euo pipefail
cd "$(dirname "$0")"

TAG="${1:-}"
TIMEOUT="${DEPLOY_TIMEOUT:-300}" # 두 서버가 모두 뜰 때까지 기다리는 최대 시간(초)

if ! [[ "$TAG" =~ ^[0-9a-f]{40}$ ]]; then
  echo "사용법: bash deploy.sh <커밋 SHA 40자리>" >&2
  exit 1
fi
if [[ ! -f .env ]]; then
  echo "$(pwd)/.env가 없습니다. .env.example을 참고해 먼저 만들어 주세요." >&2
  exit 1
fi

# .env에서 값 하나를 읽는다. 없으면 기본값을 쓴다.
env_value() {
  local value
  value="$(sed -n "s/^$1=//p" .env | tail -n 1 | tr -d '\r')"
  echo "${value:-$2}"
}

PREVIOUS="$(env_value IMAGE_TAG 없음)"
echo "배포: $PREVIOUS -> $TAG"

# 이미지를 먼저 받는다. 여기서 실패하면 떠 있는 서버와 .env는 그대로다.
IMAGE_TAG="$TAG" docker compose pull --quiet

# .env에 버전을 남긴다. 나중에 docker compose를 직접 실행해도 같은 버전이 뜬다.
if grep -q '^IMAGE_TAG=' .env; then
  sed -i "s/^IMAGE_TAG=.*/IMAGE_TAG=$TAG/" .env
else
  printf '\nIMAGE_TAG=%s\n' "$TAG" >> .env
fi

# --remove-orphans: compose.yaml에서 빠진 서비스(예전 updater)의 컨테이너를 지운다.
IMAGE_TAG="$TAG" docker compose up -d --remove-orphans

# 서버가 HTTP로 응답하면 뜬 것으로 본다. 상태 코드는 보지 않는다 (인증이 없어 401, 404가 정상이다).
deadline=$((SECONDS + TIMEOUT))
wait_for() {
  local name="$1" port="$2"
  until curl -s -o /dev/null --max-time 3 "http://127.0.0.1:$port/"; do
    if ((SECONDS >= deadline)); then
      echo "$name 이(가) ${TIMEOUT}초 안에 뜨지 않았습니다. 이전 버전: $PREVIOUS" >&2
      docker compose ps >&2
      docker compose logs --tail 80 "$name" >&2
      exit 1
    fi
    sleep 3
  done
  echo "$name 정상"
}
wait_for server-api "$(env_value API_PORT 8080)"
wait_for server-chat "$(env_value CHAT_PORT 8081)"

# conf.d만 바뀌면 컨테이너는 그대로라서 새 설정을 직접 읽게 한다. 설정이 틀리면 nginx는 이전 설정으로 계속 동작하고 배포는 실패한다.
if docker compose exec -T nginx test -f /etc/letsencrypt/live/api.1kift.com/fullchain.pem; then
  docker compose exec -T nginx nginx -t
  docker compose exec -T nginx nginx -s reload
  echo "nginx 정상"
else
  echo "HTTPS 인증서가 없어 nginx가 기다리고 있습니다. bash ~/kift/init-cert.sh를 실행해 주세요."
fi

echo "배포 완료: $TAG"
