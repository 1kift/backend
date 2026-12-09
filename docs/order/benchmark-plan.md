# 부하 테스트 계획 (5단계 결정용)

> **한 줄 요약**
>
> 4단계까지 구현한 방식들을 **실제 HTTP 경로로** 부하 테스트해서 병목을 찾는다. 대기열이나 Kafka 같은 5단계 기술은 **측정된 병목이 있을 때만** 넣는다.

<br>

| 구분 | 내용 |
|---|---|
| 🎯 목표 | 방식별 처리량, 응답 시간, 에러 분포, 병목을 측정하고 5단계가 필요한지 정한다. |
| 📌 상태 | 계획만 세웠다. 아직 실행하지 않았다. |
| 📄 결과 문서 | 실행한 뒤 [99-benchmark.md](99-benchmark.md)에 실제 수치로 쓴다. |
| ➡️ 다음 | 결과를 [7. 판단 기준](#7-결과에-따른-다음-단계-판단-기준)에 대입해 5단계를 정한다. |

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

## 2. 사전 작업 (테스트할 때 진행할 코드 변경)

### HTTP 진입점을 방식별로 고르기

지금은 `OrderController`가 `OrderService`를 바로 호출한다.
그래서 Facade 방식(synchronized, ReentrantLock, 낙관적 재시도, Lettuce, Redisson, DECR, Lua)은 HTTP로 측정할 수 없다.

| 작업 | 내용 |
|---|---|
| `order/service/OrderCreator` 인터페이스 | `OrderCreateResponse create(Long userId, String eventId)`. `OrderService`와 모든 Facade가 구현한다. 시그니처가 이미 같다. |
| 프로퍼티 `kift.order.entry` | 기본값은 `service`(지금과 같은 동작)이다. 값으로 컨트롤러가 쓸 구현체를 고른다. |
| `order/config/OrderEntryConfig` | 값에 맞는 빈 하나를 `OrderCreator`로 노출한다. 필요한 빈이 없으면(예: `redis-lua`인데 `redis-stock.enabled=false`) 기동할 때 명확한 메시지로 실패한다. |
| `OrderController` | `OrderService` 대신 `OrderCreator`를 주입받는다. |

> 📌 기존 동시성 테스트는 Facade를 직접 주입하므로 영향이 없다.
>
> 📌 구현 메모: `OrderEntryConfig`는 고른 빈을 `target::create`로 만든 새 위임 객체를 `@Primary` 빈으로 노출한다. 고른 빈을 그대로 반환하면 같은 객체가 두 빈 이름으로 등록되어 `OrderService`/Facade 타입 주입 후보가 늘기 때문이다. `@Primary`는 구현 빈 여러 개 중 컨트롤러 주입 대상을 정한다.
> `kift.order.entry`는 바깥 진입점만 고른다. 안쪽 `kift.order.stock-strategy`와의 조합은 검증하지 않으므로 3절 표대로 맞춰 준다.

<br>

### bench 프로필 (측정용 데이터 준비)

| 파일 | 역할 |
|---|---|
| `application-bench.yaml` | SQL 로그를 끄고, actuator `metrics`를 노출한다 (Hikari 커넥션 지표용). |
| `server-api/build.gradle` | `spring-boot-starter-actuator`를 추가한다. 노출은 bench 프로필에서만 한다. |
| `BenchDataInitializer` (`@Profile("bench")`) | 사용자 N명(기본 500)을 **미리 인코딩한 비밀번호 해시 하나로** 일괄 저장한다. 재고 10 이벤트를 `openAt = 지금`으로 만든다. `RedisStockService` 빈이 있으면 `load(eventId)`를 호출한다. |

> ⚠️ bench 데이터는 기존 `DataInitializer`(user1, admin1, 상품 A001/A002)와 이메일과 상품 코드가 겹치지 않게 만든다.

<br>

### k6 스크립트와 실행 스크립트 (`bench/`)

| 파일 | 역할 |
|---|---|
| `bench/order-spike.js` | `setup()`에서 `GET /api/v1/events/upcoming`으로 eventId를 얻고, 사용자 N명을 로그인시켜 토큰을 모은다. 본 시나리오는 `POST /api/v1/orders`를 폭주시킨다. `handleSummary`로 결과를 `bench/results/<방식>.json`에 저장한다. |
| `bench/run.sh` | 방식마다 ① 앱 기동(프로퍼티 지정) → ② k6 실행 → ③ `mysql`로 주문 수와 남은 재고 확인 → ④ 앱 종료를 반복한다. |

<br>

## 3. 측정 대상

초과 판매가 나는 방식(no-lock, 트랜잭션 안 synchronized)은 뺀다.

| # | 방식 | `kift.order.entry` | `kift.order.stock-strategy` | Redis 플래그 |
|:---:|---|---|---|---|
| 1 | Facade synchronized | `synchronized` | `no-lock` | - |
| 2 | Facade ReentrantLock | `reentrant-lock` | `no-lock` | - |
| 3 | 비관적 락 | `service` | `pessimistic` | - |
| 4 | 낙관적 락 + 재시도 | `optimistic-retry` | `optimistic` | - |
| 5 | 조건부 UPDATE | `service` | `conditional-update` | - |
| 6 | Lettuce 스핀 락 | `lettuce` | `no-lock` | `redis-lock.enabled` |
| 7 | Redisson | `redisson` | `no-lock` | `redis-lock.enabled` |
| 8 | Redis DECR | `redis-decr` | `conditional-update` | `redis-stock.enabled` |
| 9 | Redis Lua | `redis-lua` | `conditional-update` | `redis-stock.enabled` |

<br>

## 4. 시나리오

| 항목 | 설정 |
|---|---|
| 상황 | 오픈 순간 요청 폭주 |
| 재고 | 10개 |
| 부하 | k6 `constant-arrival-rate`로 짧은 구간에 요청을 몰아넣는다 (예: 1000 req/s × 10초, VU 상한 500) |
| 사용자 | bench 사용자 N명의 토큰을 돌려 쓴다 |
| 반복 | 방식마다 2회 실행하고, 문서에는 두 번째 값을 쓴다 (워밍업 영향 줄이기) |

> ⚠️ 위 부하 수치는 **예시**다. 먼저 한 방식으로 돌려 보고, 로컬 머신이 감당하는 수준에 맞춰 정한다. 정한 값은 모든 방식에 똑같이 쓴다.

<br>

## 5. 측정 지표

| 지표 | 어디서 | 보는 이유 |
|---|---|---|
| 처리량 (req/s) | k6 `http_reqs` | 같은 시간에 몇 건을 처리하는가 |
| 응답 시간 p50 / p95 / p99 | k6 `http_req_duration` | 대부분의 요청과 느린 꼬리가 얼마나 기다리는가 |
| 상태 코드별 수 (201 / 409 / 503 / 기타) | k6 커스텀 카운터 | 성공, 품절, 락 타임아웃·재시도 소진, 서버 오류 분포 |
| Hikari 커넥션 대기 | actuator `hikaricp.connections.pending`, `active` | DB 커넥션이 병목인가 |
| ✅ 정확성 | `mysql`로 주문 수와 남은 재고 조회 | 부하가 커져도 주문 = 재고인가 |

<br>

## 6. 환경

| 항목 | 설정 |
|---|---|
| 앱 | 로컬에서 `server-api` 실행 (`--spring.profiles.active=bench` + 방식별 프로퍼티) |
| DB | 로컬 MySQL 8.0 (`localhost:3306/kift`, `ddl-auto: create`라 기동할 때마다 초기화) |
| Redis | `server-chat/compose.yaml` (redis:7.4) |
| k6 | Docker `grafana/k6`, 대상 주소 `host.docker.internal:8080` |
| 준비 | Docker Desktop을 켠다 |

> ⚠️ 앱, DB, Redis, k6가 **한 머신**에서 돈다. 절대 수치가 아니라 **방식끼리의 상대 비교**로만 쓴다.

<br>

## 7. 결과에 따른 다음 단계 판단 기준

측정하기 전에 **목표치를 먼저 정한다** (예: p99 응답 시간, 5xx 비율 0%).
그다음 4단계 Lua의 결과를 기준으로 아래 표에 대입한다.

| 관찰 | 의미 | 다음 조치 |
|---|---|---|
| 목표치를 만족한다. 5xx와 커넥션 대기가 없다. | 병목 없음 | **아무것도 넣지 않는다.** "도입하지 않은 이유"를 결과 문서에 남긴다. |
| 커넥션 대기가 크다. 원인이 JWT 필터의 요청당 사용자 조회다. | 인증 경로가 병목 | **사용자 조회 캐싱이 먼저**다. 대기열보다 훨씬 싸다. |
| API 서버가 포화된다 (응답 시간 급증, 5xx, 타임아웃). DB와 Redis는 여유가 있다. | 입구 트래픽이 병목 | **입장 대기열(Redis ZSET)**을 검토한다. 순번을 주고 N명씩만 주문 API에 들여보내며, 품절되면 대기열을 바로 닫는다. |
| 성공 경로(DB 트랜잭션)가 느려서 응답을 DB와 떼어 놓아야 한다. | DB 쓰기 지연이 병목 | **Kafka 비동기 저장**을 검토한다. Redis 선차감은 유지하고 consumer가 DB 저장만 한다. 재고 1~10에서는 가능성이 낮다. |
| 재고가 커지거나(수백 개 이상) 엄격한 선착순이 요구된다. | 요구사항이 바뀜 | **Kafka 순수 대기열**을 검토한다. 재고 1~10에서는 품절 요청까지 큐를 거쳐 오히려 불리하다. |

> 💡 결론이 "도입하지 않는다"여도 좋은 결과다. **측정해서 필요 없음을 확인했다**는 것 자체가 기술 선택의 근거가 된다.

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

## 8. 진행 순서 요약

- [ ] 2절의 사전 작업(진입점 선택, bench 프로필, k6·실행 스크립트)을 구현한다.
- [ ] `./gradlew :server-api:test` 전체를 돌려 기존 테스트가 통과하는지 확인한다.
- [ ] 방식 하나로 먼저 돌려서 결과 JSON과 정확성 확인이 나오는지 보고, 부하 수치를 정한다.
- [ ] 9개 방식을 2회씩 실행한다.
- [ ] [99-benchmark.md](99-benchmark.md)에 실제 수치로 결과를 쓰고, 7절 기준으로 5단계를 결정한다.
- [ ] `plan.md`와 README 단계 표를 갱신한다.
