#!/usr/bin/env bash
# 방식 × 사용자 수 × 패턴 × 회차마다: 앱 기동 → 지표 샘플링 + k6 → 정확성 확인 → 앱 종료.
# 사용법과 사전 준비는 bench/README.md.
#
# 고를 값 (환경 변수, 공백으로 구분)
#   METHODS   기본: 아래 METHOD_ARGS의 9개 전부
#   USER_COUNTS  기본: "500 1000"
#   PATTERNS  기본: "once burst"
#   ROUNDS    기본: "1 2"   (문서에는 2회차 값을 쓴다)
#   SKIP_BUILD=1  jar를 다시 빌드하지 않는다
#   EXTRA_ARGS  기본 설정 대신 바꿔 볼 앱 프로퍼티 (예: "--spring.datasource.maximum-pool-size=30")
#   JAVA_OPTS   JVM 옵션 (예: "-Xmx2g")
#   TAG         EXTRA_ARGS나 JAVA_OPTS를 쓸 때 결과 이름 뒤에 붙일 이름 (예: pool30 → redis-lua-u1000-burst-r2-pool30)
#
# 예) METHODS="redis-lua" USER_COUNTS="20" PATTERNS="once" ROUNDS="1" bench/run.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BENCH="$ROOT/bench"
RESULTS="$BENCH/results"
JAR="$ROOT/server-api/build/libs/app.jar"
PORT=8080
# localhost는 Windows에서 IPv6(::1)를 먼저 시도해 요청마다 느려진다
APP_URL="http://127.0.0.1:$PORT"
REDIS_CONTAINER="${REDIS_CONTAINER:-kift-redis}"
K6_IMAGE="${K6_IMAGE:-grafana/k6:latest}"
export MYSQL_PWD="${MYSQL_PWD:-root}"
MYSQL=(mysql -h 127.0.0.1 -P 3306 -u root -N -B kift)

# 측정 대상: 주문 수 = 재고가 보장되는 방식만 (0단계, 트랜잭션 안 synchronized 제외)
declare -A METHOD_ARGS=(
  [facade-synchronized]="--kift.order.entry=synchronized --kift.order.stock-strategy=no-lock"
  [reentrant-lock]="--kift.order.entry=reentrant-lock --kift.order.stock-strategy=no-lock"
  [pessimistic]="--kift.order.entry=service --kift.order.stock-strategy=pessimistic"
  [optimistic-retry]="--kift.order.entry=optimistic-retry --kift.order.stock-strategy=optimistic"
  [conditional-update]="--kift.order.entry=service --kift.order.stock-strategy=conditional-update"
  [lettuce]="--kift.order.entry=lettuce --kift.order.stock-strategy=no-lock --kift.order.redis-lock.enabled=true"
  [redisson]="--kift.order.entry=redisson --kift.order.stock-strategy=no-lock --kift.order.redis-lock.enabled=true"
  [redis-decr]="--kift.order.entry=redis-decr --kift.order.stock-strategy=conditional-update --kift.order.redis-stock.enabled=true"
  [redis-lua]="--kift.order.entry=redis-lua --kift.order.stock-strategy=conditional-update --kift.order.redis-stock.enabled=true"
)
ALL_METHODS="facade-synchronized reentrant-lock pessimistic optimistic-retry conditional-update lettuce redisson redis-decr redis-lua"

METHODS="${METHODS:-$ALL_METHODS}"
USER_COUNTS="${USER_COUNTS:-500 1000}"
PATTERNS="${PATTERNS:-once burst}"
ROUNDS="${ROUNDS:-1 2}"
EXTRA_ARGS="${EXTRA_ARGS:-}"
JAVA_OPTS="${JAVA_OPTS:-}"
TAG="${TAG:-}"

log() { echo "[$(date +%H:%M:%S)] $*"; }
die() { echo "ERROR: $*" >&2; exit 1; }

# ---------- 사전 확인 ----------
if [[ -n "$EXTRA_ARGS$JAVA_OPTS" && -z "$TAG" ]]; then die "EXTRA_ARGS나 JAVA_OPTS를 쓰면 TAG도 준다 (기본 설정 결과를 덮어쓰지 않게)"; fi
[[ "$TAG" =~ ^[A-Za-z0-9_.]*$ ]] || die "TAG는 영문, 숫자, _ . 만 쓴다: $TAG"
for m in $METHODS; do
  [[ -n "${METHOD_ARGS[$m]:-}" ]] || die "알 수 없는 방식: $m (가능: $ALL_METHODS)"
done
# 앱은 Java 25로 빌드된다. JAVA를 주지 않으면 PATH의 java, 25 미만이면 ~/.jdks의 25를 찾는다.
java_major() { "$1" -version 2>&1 | head -1 | sed -E 's/.*version "([0-9]+).*/\1/'; }
JAVA="${JAVA:-java}"
if ! command -v "$JAVA" >/dev/null || [[ "$(java_major "$JAVA")" -lt 25 ]]; then
  JAVA="$(ls -d "$HOME"/.jdks/*25* 2>/dev/null | sort -V | tail -1)/bin/java"
fi
[[ -x "$JAVA" || -x "$JAVA.exe" ]] && [[ "$(java_major "$JAVA")" -ge 25 ]] \
  || die "Java 25가 필요하다: JAVA=/path/to/jdk-25/bin/java bench/run.sh"
command -v mysql >/dev/null || die "mysql CLI가 없다"
command -v node >/dev/null || die "node가 없다 (지표 샘플러, 결과 표)"
command -v docker >/dev/null || die "docker가 없다"
docker info >/dev/null 2>&1 || die "Docker Desktop이 꺼져 있다"
"${MYSQL[@]}" -e "select 1" >/dev/null || die "MySQL(localhost:3306/kift, root)에 접속할 수 없다"
if [[ "$METHODS" == *redis* || "$METHODS" == *lettuce* ]]; then
  docker exec "$REDIS_CONTAINER" redis-cli ping >/dev/null 2>&1 \
    || die "Redis 컨테이너($REDIS_CONTAINER)가 없다: docker compose -f server-chat/compose.yaml up -d"
fi
if curl -s -o /dev/null "$APP_URL/actuator/health"; then
  die "$PORT 포트에 이미 서버가 떠 있다. 끄고 다시 실행한다"
fi

if [[ "${SKIP_BUILD:-0}" != "1" ]]; then
  log "bootJar 빌드"
  (cd "$ROOT" && ./gradlew :server-api:bootJar -q)
fi
[[ -f "$JAR" ]] || die "jar가 없다: $JAR"
mkdir -p "$RESULTS"

# Docker에 넘길 bench 경로 (Git Bash면 Windows 경로로)
if command -v cygpath >/dev/null; then BENCH_MOUNT="$(cygpath -w "$BENCH")"; else BENCH_MOUNT="$BENCH"; fi

APP_PID=""
SAMPLER_PID=""
cleanup() {
  [[ -n "$SAMPLER_PID" ]] && kill "$SAMPLER_PID" 2>/dev/null || true
  [[ -n "$APP_PID" ]] && kill "$APP_PID" 2>/dev/null || true
}
trap cleanup EXIT

# ---------- 지표 ----------
# 샘플러는 node로 돈다 (bench/sampler.js). 셸 루프는 Git Bash의 프로세스 생성이 느려 0.5초 간격을 못 맞춘다.

max_col() { # 샘플 파일에서 열의 최댓값
  awk -v c="$2" 'NR>1 && $c!="" { if (m=="" || $c+0>m) m=$c+0 } END { print (m=="" ? "null" : m) }' "$1"
}

# ---------- 앱 ----------
start_app() {
  local args="$1" logfile="$2"
  # shellcheck disable=SC2086
  # shellcheck disable=SC2086
  "$JAVA" $JAVA_OPTS -jar "$JAR" --spring.profiles.active=bench $args > "$logfile" 2>&1 &
  APP_PID=$!
  for _ in $(seq 1 120); do
    # readiness는 ApplicationRunner(BenchDataInitializer: 데이터 저장 + Redis 적재)가 모두 끝나야 UP이 된다.
    # 전체 health는 Redis가 꺼져 있으면 DOWN이라(Redis를 안 쓰는 방식도) 쓰지 않는다.
    if curl -s "$APP_URL/actuator/health/readiness" | grep -q '"status":"UP"'; then return 0; fi
    kill -0 "$APP_PID" 2>/dev/null || die "앱이 기동 중 종료됐다. 로그: $logfile"
    sleep 1
  done
  die "앱이 120초 안에 뜨지 않았다. 로그: $logfile"
}

stop_app() {
  kill "$APP_PID" 2>/dev/null || true
  for _ in $(seq 1 30); do
    curl -s -o /dev/null "$APP_URL/actuator/health" || break
    sleep 1
  done
  wait "$APP_PID" 2>/dev/null || true
  APP_PID=""
}

# ---------- 실행 ----------
for method in $METHODS; do
  for users in $USER_COUNTS; do
    for pattern in $PATTERNS; do
      for round in $ROUNDS; do
        label="${method}-u${users}-${pattern}-r${round}${TAG:+-$TAG}"
        log "=== $label ==="

        start_app "${METHOD_ARGS[$method]} --kift.bench.users=$users $EXTRA_ARGS" "$RESULTS/$label.app.log"
        event_id="$("${MYSQL[@]}" -e "select event_id from event limit 1")"

        node "$BENCH/sampler.js" "$APP_URL" "$RESULTS/$label.samples.txt" &
        SAMPLER_PID=$!

        k6_status=0
        MSYS_NO_PATHCONV=1 docker run --rm -i \
          -v "$BENCH_MOUNT:/bench" -w /bench \
          -e BASE_URL="http://host.docker.internal:$PORT" \
          -e USERS="$users" -e PATTERN="$pattern" -e LABEL="$label" \
          "$K6_IMAGE" run --quiet order-spike.js || k6_status=$?

        kill "$SAMPLER_PID" 2>/dev/null || true
        wait "$SAMPLER_PID" 2>/dev/null || true
        SAMPLER_PID=""

        # 정확성: 주문 수와 남은 재고 (DB는 기동마다 ddl-auto: create로 초기화되어 이 실행의 데이터만 있다)
        orders="$("${MYSQL[@]}" -e "select count(*) from orders")"
        db_stock="$("${MYSQL[@]}" -e "select remaining_stock from event limit 1")"
        total_stock="$("${MYSQL[@]}" -e "select total_stock from event limit 1")"
        redis_stock="null"
        if [[ "${METHOD_ARGS[$method]}" == *redis-stock.enabled=true* ]]; then
          redis_stock="$(docker exec "$REDIS_CONTAINER" redis-cli GET "event:stock:$event_id" | tr -d '\r')"
          [[ -n "$redis_stock" ]] || redis_stock="null"
        fi
        server_errors="$(grep -c ' ERROR ' "$RESULTS/$label.app.log" || true)"

        s="$RESULTS/$label.samples.txt"
        cat > "$RESULTS/$label.server.json" <<EOF
{
  "label": "$label",
  "method": "$method",
  "users": $users,
  "pattern": "$pattern",
  "round": $round,
  "appArgs": "${METHOD_ARGS[$method]}",
  "tag": "$TAG",
  "extraArgs": "$EXTRA_ARGS",
  "javaOpts": "$JAVA_OPTS",
  "k6ExitCode": $k6_status,
  "correctness": {
    "totalStock": $total_stock,
    "orders": $orders,
    "dbRemainingStock": $db_stock,
    "redisRemainingStock": $redis_stock
  },
  "serverMax": {
    "hikariActive": $(max_col "$s" 2),
    "hikariPending": $(max_col "$s" 3),
    "tomcatBusyThreads": $(max_col "$s" 4),
    "processCpu": $(max_col "$s" 5)
  },
  "appErrorLogLines": $server_errors
}
EOF
        log "주문 $orders / 재고 $total_stock, DB 남은 재고 $db_stock, Redis 남은 재고 $redis_stock, k6 종료 코드 $k6_status"

        stop_app
      done
    done
  done
done

log "완료. 표 만들기: node bench/summarize.js"
