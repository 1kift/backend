# 부하 테스트 계획 (단계별 병목 확인 → 최종 방식 선택)

> **한 줄 요약**
>
> 2~4단계 방식을 **실제 HTTP 경로로** 사용자 500명, 1000명이 몰리는 상황에서 측정한다. 단계마다 측정된 병목을 근거로 "왜 다음 단계로 갔는지"를 남기고, **1000명까지 병목 없이 처리하는 방식**을 최종 선택한다. 대기열이나 Kafka 같은 5단계 기술은 **측정된 병목이 있을 때만** 넣는다.

<br>

| 구분 | 내용 |
|---|---|
| 🎯 목표 | 방식별 처리량, 응답 시간, 에러 분포, 서버 자원(커넥션, 스레드, CPU)을 측정해 병목을 찾고 최종 방식을 정한다. |
| 📌 상태 | ✅ 준비 완료 (코드, k6·실행 스크립트). **아직 측정하지 않았다.** |
| 🛠 실행 | [bench/README.md](../../bench/README.md) |
| 📄 결과 문서 | 실행한 뒤 [99-benchmark.md](99-benchmark.md)에 실제 수치로 쓴다 (형식은 [8절](#8-결과-문서-99-benchmarkmd-형식)). |

<br>

## 1. 왜 5단계보다 부하 테스트가 먼저인가

5단계 후보로 row 분할 + SKIP LOCKED, Kafka 대기열, 입장 대기열을 검토했다.
결론은 **"지금은 근거가 없다"**였다.

| 근거 | 설명 |
|---|---|
| 재고가 항상 1~10개다 | DB에 실제로 써야 하는 주문은 최대 10건이다. 나머지 요청은 전부 품절 응답을 받는다. |
| 4단계가 이미 DB를 보호한다 | Redis Lua가 재고를 통과한 요청만 DB로 보낸다. 나머지는 Redis에서 바로 거절된다. |
| 정확성은 이미 해결됐다 | 2~4단계 방식 모두 주문 수가 재고 수와 같았다. |
| 새 기술은 비용이 크다 | Kafka는 브로커 운영, 비동기 API(202 + 결과 조회), 메시지 재처리를 새로 다뤄야 한다. |

> 💡 대기열은 정확성이 아니라 **트래픽 폭주를 견디려고** 넣는 기술이다.
> 폭주를 못 견딘다는 근거는 측정으로만 얻을 수 있다.

<br>

## 2. 사전 작업 (✅ 완료)

### HTTP 진입점을 방식별로 고르기 ✅

| 작업 | 내용 |
|---|---|
| `order/service/OrderCreator` 인터페이스 | `OrderService`와 모든 Facade가 구현한다. |
| 프로퍼티 `kift.order.entry` | 기본값은 `service`. 값으로 컨트롤러가 쓸 구현체를 고른다. |
| `order/config/OrderEntryConfig` | 값에 맞는 빈 하나를 `@Primary` 위임 객체로 노출한다. 필요한 빈이 없으면 기동할 때 실패한다. 계정당 1회 주문의 ⓪ 사전 조회도 여기서 한다. |
| `OrderController` | `OrderCreator`를 주입받는다. |

> 📌 `kift.order.entry`는 바깥 진입점만 고른다. 안쪽 `kift.order.stock-strategy`와의 조합은 검증하지 않으므로 3절 표대로 맞춘다.

<br>

### bench 프로필 ✅

| 파일 | 역할 |
|---|---|
| `server-api/build.gradle` | `spring-boot-starter-actuator` 추가 |
| `application.yaml` | 기본 프로필은 actuator를 HTTP로 **노출하지 않는다** (`exclude: "*"`, 404) |
| `application-bench.yaml` | SQL 로그 off, `health`, `metrics` 노출, Tomcat MBean 등록(`tomcat.threads.busy` 지표), **주문 만료 스케줄러 off**, `kift.bench.users`(기본 1000), `kift.bench.stock`(기본 10) |
| `SecurityConfig` | `GET /actuator/health/**`, `/actuator/metrics/**` 허용. 노출은 bench에서만 되므로 기본 프로필은 404 그대로다. |
| `bench/BenchDataInitializer` (`@Profile("bench")`) | 사용자 N명(`bench{i}@kift.io` / `bench1234`)을 **해시 하나로** 일괄 저장, 상품 `BENCH01`, 재고 10 이벤트(`openAt = 지금`). 커밋 뒤 `RedisStockService` 빈이 있으면 `load(eventId)`. |

> ⚠️ 만료 스케줄러를 끄는 이유: 결제하지 않은 주문은 1분 뒤 만료되고 재고가 돌아온다. 측정 직후 "주문 수 = 재고, 남은 재고 0"을 확인하기 전에 재고가 돌아오면 정확성 판정이 흔들린다.
>
> bench 데이터는 기존 `DataInitializer`(user1, admin1, 상품 A001/A002)와 이메일, 닉네임, 전화번호, 상품 코드가 겹치지 않는다.

<br>

### k6 스크립트와 실행 스크립트 (`bench/`) ✅

| 파일 | 역할 |
|---|---|
| `bench/order-spike.js` | `setup()`에서 `GET /api/v1/events/upcoming`으로 eventId를 얻고 사용자 N명을 로그인시킨다. 모든 VU가 같은 시각에 출발해 `POST /api/v1/orders`를 보낸다. 결과는 `bench/results/<label>.k6.json`. |
| `bench/run.sh` | 방식 × 사용자 수 × 패턴 × 회차마다 ① 앱 기동(bench + 방식 프로퍼티) → ② 서버 지표 샘플러 시작 → ③ k6(Docker) → ④ `mysql`/`redis-cli`로 주문 수와 남은 재고 확인 → ⑤ 앱 종료. 결과는 `<label>.server.json`, `<label>.samples.txt`. |
| `bench/summarize.js` | 결과를 99-benchmark.md에 붙일 markdown 표로 만든다. 목표치 충족 여부도 판정한다. |

<br>

## 3. 측정 대상

**주문 수와 재고가 맞지 않는 방식(0단계 no-lock, 트랜잭션 안 synchronized)은 측정하지 않는다.** 정확성이 깨지는 방식은 성능을 비교할 의미가 없다. 이 두 방식이 왜 탈락했는지는 [00-no-lock.md](00-no-lock.md), [01-synchronized.md](01-synchronized.md)의 동시성 테스트 결과를 근거로 쓴다.

| # | 단계 | 방식 | `kift.order.entry` | `kift.order.stock-strategy` | Redis 플래그 | `run.sh` 이름 |
|:---:|:---:|---|---|---|---|---|
| 1 | 1 | Facade synchronized | `synchronized` | `no-lock` | - | `facade-synchronized` |
| 2 | 1 | Facade ReentrantLock | `reentrant-lock` | `no-lock` | - | `reentrant-lock` |
| 3 | 2 | 비관적 락 | `service` | `pessimistic` | - | `pessimistic` |
| 4 | 2 | 낙관적 락 + 재시도 | `optimistic-retry` | `optimistic` | - | `optimistic-retry` |
| 5 | 2 | 조건부 UPDATE | `service` | `conditional-update` | - | `conditional-update` |
| 6 | 3 | Lettuce 스핀 락 | `lettuce` | `no-lock` | `redis-lock.enabled` | `lettuce` |
| 7 | 3 | Redisson | `redisson` | `no-lock` | `redis-lock.enabled` | `redisson` |
| 8 | 4 | Redis DECR | `redis-decr` | `conditional-update` | `redis-stock.enabled` | `redis-decr` |
| 9 | 4 | Redis Lua | `redis-lua` | `conditional-update` | `redis-stock.enabled` | `redis-lua` |

> 📌 1단계(JVM 락)는 **서버 2대에서 깨진다**는 한계가 있지만, 부하 테스트는 서버 1대로 한다. 이 한계는 [01-synchronized.md](01-synchronized.md)의 결과를 인용한다.

<br>

## 4. 시나리오

| 항목 | 설정 |
|---|---|
| 상황 | 오픈 순간 요청 폭주 |
| 재고 | 10개 |
| 사용자 수 | **500명, 1000명** (k6 VU = 사용자 수, 사용자마다 다른 계정. 토큰은 setup에서 미리 받는다) |
| 패턴 ① `once` (동시 1회) | N명이 같은 시각에 **1번씩** 누른다 |
| 패턴 ② `burst` (연타) | N명이 **최대 10초 동안** 누른다. 확정 응답(201, `OUT_OF_STOCK`, `ALREADY_ORDERED`)을 받으면 멈추고, 그 밖의 응답(503, 5xx, 타임아웃)이면 50~150ms 쉬고 다시 누른다 |
| 반복 | 조합마다 2회 실행하고, 문서에는 **2회차** 값을 쓴다 (워밍업 영향 줄이기). 1회차 원본도 보관한다 |
| 실행 수 | 9개 방식 × 2(사용자 수) × 2(패턴) × 2회 = **72회** |
| 서버 설정 | 기본값 그대로 (Tomcat 스레드 200, Hikari 커넥션 10, 락 대기 5초, 낙관적 재시도 50회) |
| 요청 타임아웃 | 30초 |

> 📌 **계정당 1회 주문 제한**([one-order-per-user.md](one-order-per-user.md)) 때문에, 성공한 10명이 다시 눌러도 주문은 늘지 않고 `ALREADY_ORDERED`가 나온다. 그래서 409를 에러 코드로 나눠 센다.

<br>

## 5. 측정 지표와 목표치

### 지표

| 지표 | 어디서 | 보는 이유 |
|---|---|---|
| 처리량 (req/s) | 주문 요청 수 ÷ 주문 구간 길이 (k6) | 같은 시간에 몇 건을 처리하는가 |
| 응답 시간 p50 / p95 / p99 / max | k6 `order_duration` (주문 요청만. 로그인은 제외) | 대부분의 요청과 느린 꼬리가 얼마나 기다리는가 |
| 확정 응답까지 시간 p95 | k6 `user_final_time` | 사용자가 결과(성공/품절)를 알기까지 걸린 시간 (`burst`는 재시도 포함) |
| 응답 종류별 수 | k6 카운터. 409·503은 body의 `error.code`로 나눈다 | 성공(201), 품절, 이미 참여, 락 타임아웃, 재시도 소진, 재고 미적재, 5xx, 타임아웃 |
| 확정 응답을 못 받은 사용자 수 | k6 `users_without_final` | 끝까지 결과를 모르고 떠난 사용자 |
| Hikari `active`, `pending` 최대 | actuator, 실행 중 0.5초 간격 | DB 커넥션이 병목인가 |
| Tomcat busy 스레드 최대 | actuator `tomcat.threads.busy` | 요청 스레드가 포화됐나 (기본 200) |
| 프로세스 CPU 최대 | actuator `process.cpu.usage` | 앱 CPU가 포화됐나 |
| ✅ 정확성 | `mysql`(주문 수, DB 남은 재고), `redis-cli`(Redis 남은 재고) | 부하가 커져도 주문 = 재고인가 |

### 목표치 ("병목 없이 안전하게 처리"의 정의, 측정 전에 고정)

| 기준 | 값 |
|---|---|
| 정확성 | 주문 수 = 10, DB 남은 재고 = 0 (Redis 방식은 Redis 남은 재고도 0) |
| 실패 | 503 0건, 5xx 0건, 타임아웃 0건, 확정 응답을 못 받은 사용자 0명 |
| 응답 시간 | 주문 요청 p95 < 500ms, p99 < 1s |
| 자원 | Hikari `pending`이 계속 쌓이지 않는다 (`samples.txt`로 확인) |

<br>

## 6. 환경

| 항목 | 설정 |
|---|---|
| 앱 | 로컬에서 `server-api` jar 실행 (Java 25, `--spring.profiles.active=bench` + 방식별 프로퍼티) |
| DB | 로컬 MySQL 8.0 (`localhost:3306/kift`, `ddl-auto: create`라 기동할 때마다 초기화) |
| Redis | `server-chat/compose.yaml` (redis:7.4) |
| k6 | Docker `grafana/k6`, 대상 주소 `host.docker.internal:8080` |

> ⚠️ 앱, DB, Redis, k6가 **한 머신**에서 돈다. 절대 수치가 아니라 **방식끼리의 상대 비교**로만 쓴다. 결과 문서에 CPU, 메모리 등 머신 사양을 같이 적는다.

<br>

## 7. 결과에 따른 다음 단계 판단 기준

단계마다 아래 표에 대입해 병목을 정하고, 그 병목이 다음 단계에서 해소되는지 수치로 확인한다.

| 관찰 | 의미 | 다음 조치 |
|---|---|---|
| 목표치를 만족한다. 5xx와 커넥션 대기가 없다. | 병목 없음 | **아무것도 넣지 않는다.** "도입하지 않은 이유"를 결과 문서에 남긴다. |
| 락 대기로 응답 시간이 사용자 수에 비례해 늘거나 503(락 타임아웃)이 난다. | 직렬화(락)가 병목 | 락 범위를 줄이는 다음 단계(DB 조건부 UPDATE → Redis 원자 연산)와 비교한다. |
| 503(재시도 소진)이 나거나 재시도로 요청이 늘어난다. | 낙관적 락 충돌이 병목 | 충돌이 없는 방식(조건부 UPDATE, Redis 원자 연산)과 비교한다. |
| 커넥션 대기가 크다. 원인이 JWT 필터의 요청당 사용자 조회다. | 인증 경로가 병목 | **사용자 조회 캐싱이 먼저**다. 대기열보다 훨씬 싸다. |
| 커넥션 대기가 크다. 원인이 재고 차감 쿼리다. | DB가 병목 | DB 앞에서 거르는 Redis 재고(4단계)와 비교한다. |
| API 서버가 포화된다 (Tomcat busy 200, CPU 포화, 응답 시간 급증, 5xx, 타임아웃). DB와 Redis는 여유가 있다. | 입구 트래픽이 병목 | **입장 대기열(Redis ZSET)**을 검토한다. 순번을 주고 N명씩만 주문 API에 들여보내며, 품절되면 대기열을 바로 닫는다. |
| 성공 경로(DB 트랜잭션)가 느려서 응답을 DB와 떼어 놓아야 한다. | DB 쓰기 지연이 병목 | **Kafka 비동기 저장**을 검토한다. Redis 선차감은 유지하고 consumer가 DB 저장만 한다. 재고 1~10에서는 가능성이 낮다. |
| 재고가 커지거나(수백 개 이상) 엄격한 선착순이 요구된다. | 요구사항이 바뀜 | **Kafka 순수 대기열**을 검토한다. 재고 1~10에서는 품절 요청까지 큐를 거쳐 오히려 불리하다. |

> 💡 결론이 "도입하지 않는다"여도 좋은 결과다. **측정해서 필요 없음을 확인했다**는 것 자체가 기술 선택의 근거가 된다.
>
> ⚠️ 서술은 **측정값을 따른다.** 어떤 단계가 1000명을 문제없이 처리하면 "여기서도 충분했다"고 그대로 쓰고, 다음 단계로 간 이유는 그 단계에서 실제로 나온 수치로만 쓴다.

<details>
<summary>검토했던 대안 요약</summary>

**대기열의 두 형태**

| | 순수 대기열 | Redis 선차감 + 비동기 저장 |
|---|---|---|
| 흐름 | 모든 요청을 큐에 넣고, consumer가 DB에서 재고 판정·차감·주문 저장 | 4단계 Lua로 판정하고, 통과한 요청만 큐에 넣어 consumer가 DB 저장 |
| 재고 위치 | DB 한 곳 | Redis와 DB 두 곳 (보상, 대사 필요) |
| 장점 | 락 없이 정확, 선착순 보장, 일시적 품절 없음 | 응답이 빠르다, 품절 요청은 큐에 들어가지 않는다 |
| 단점 | 품절 요청도 큐를 거친다, consumer 1개가 처리량 상한 | 4단계의 한계가 그대로이고, 큐 유실과 consumer 실패 처리가 더해진다 |

**Kafka 도입 비용**

- 브로커 운영 (로컬 compose에 Kafka(KRaft) 추가, 테스트에 `testcontainers-kafka` 추가)
- API가 비동기로 바뀐다 (202 접수 → 결과 조회 API 또는 알림)
- consumer 실패 시 재처리, 중복 처리 방지(멱등성)
- 이벤트별 순서 보장은 partition key를 eventId로 둔다

**consumer 위치**

- 같은 모듈(`server-api`)에 둬도 DB로 가는 동시성은 consumer 수로 똑같이 제한된다.
- `server-consumer` 모듈 분리는 API와 consumer를 **따로 확장·배포해야 할 때** 의미가 있다. 이때 `OrderService`, `StockReserver`, `OrderErrorCode`를 공통 모듈로 옮겨야 한다.

</details>

<br>

## 8. 결과 문서 (99-benchmark.md) 형식

1. **요약**: 최종 선택 방식과 한 줄 근거
2. **환경과 조건**: 머신 사양, 4~6절 조건, 목표치, 실행 명령
3. **단계별 결과** (1 → 4단계 순서). 단계마다:
   - 500명/1000명 × `once`/`burst` 결과 표 (`node bench/summarize.js` 출력)
   - **관찰된 병목**: 어떤 수치가 목표를 벗어났고, 서버 지표(Hikari 대기, Tomcat busy, CPU)로 본 원인
   - **그래서 다음 단계로 갔다**: "○단계는 1000명 연타에서 p99 ○ms, 503 ○건이 나왔다. 원인은 ○○다. 이를 줄이려고 ○단계로 갔다." 형식
4. **전체 비교 표**: 9개 방식 한눈에
5. **최종 선택**: 목표치를 모두 만족한 방식 중 선택 이유, 5단계(대기열/Kafka) 도입 여부와 근거 (7절 기준)
6. **한계**: 한 머신, 서버 1대, 재고 10

<br>

## 9. 진행 순서

- [x] 2절의 사전 작업(진입점 선택, bench 프로필, k6·실행 스크립트)을 구현한다.
- [ ] `./gradlew :server-api:test` 전체를 돌려 기존 테스트가 통과하는지 확인한다.
- [ ] 스모크 실행으로 결과 JSON과 정확성 확인이 나오는지 본다 (`bench/README.md`의 스모크 명령).
- [ ] 9개 방식 × 500/1000명 × `once`/`burst`를 2회씩 실행한다 (`bench/run.sh`).
- [ ] [99-benchmark.md](99-benchmark.md)에 8절 형식으로 결과를 쓰고, 7절 기준으로 최종 방식과 5단계 여부를 정한다.
- [ ] `plan.md`와 README 단계 표를 갱신한다.
