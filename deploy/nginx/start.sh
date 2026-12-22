#!/bin/sh
# nginx 컨테이너의 시작 명령. 인증서가 없으면 nginx가 켜지지 않으므로 생길 때까지 기다린다.
# 인증서는 처음 한 번 deploy/init-cert.sh로 발급한다.
CERT=/etc/letsencrypt/live/api.1kift.com/fullchain.pem

if [ ! -f "$CERT" ]; then
  echo "인증서가 없습니다. EC2에서 bash ~/kift/init-cert.sh를 실행해 주세요."
  until [ -f "$CERT" ]; do sleep 2; done
fi

# certbot이 갱신한 인증서를 읽도록 6시간마다 설정을 다시 읽는다.
(while sleep 6h; do nginx -s reload; done) &

exec nginx -g 'daemon off;'
