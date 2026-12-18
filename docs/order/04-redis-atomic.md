# 4단계: Redis 원자 연산 (DECR → Lua)

> **한 줄 요약**
> 
> 락 대신 **Redis에서 재고 숫자를 원자적으로** 줄였다. 두 방식 모두 정확히 5건이었고, 재고가 없는 95건은 **DB에 가지 않고** 바로 거절됐다. 대신 DB가 실패하면 Redis 재고를 되돌리는 **보상**이 필요하다.

<br>

| 구분 | 내용 |
|---|---|
| 🎯 목표 | 락 없이 재고 판정을 Redis에서 끝내서, 통과한 요청(최대 재고 수)만 DB에 보낸다. |
| ✅ 결과 | DECR, Lua 모두 주문 5건, DB 재고 0, Redis 재고 0. DB 실패 시 Redis 재고도 5로 복구됐다. |
| ⚠️ 한계 | 재고가 Redis와 DB 두 곳에 있다. 둘을 맞추는 일(적재, 보상, 대사)이 새로 생겼다. |
| ➡️ 다음 | 부하 테스트로 병목을 확인한 뒤 5단계를 정한다 ([계획](benchmark-plan.md)). |

<br>

## 1. 이전 단계의 문제

[3단계](03-redis-lock.md) Redis 락은 서버 2대에서도 정확했다.
하지만 같은 이벤트의 요청 100건이 락 안에서 **하나씩** 처리됐다. **재고가 없는 95건도** 락을 잡고 DB에서 확인한 뒤에야 `OUT_OF_STOCK`을 받았다.

➡️ 락을 잡지 않고 **재고 숫자 자체를 Redis에서** 줄인다. 재고 판정이 Redis 명령 하나로 끝난다.

<br>

## 2. 구현

### 전체 흐름

```
주문 요청
  │
  ▼
Redis 재고 차감 (원자적) ─── 실패 → OUT_OF_STOCK (DB에 가지 않음)
  │ 성공
  ▼
orderService.create()       @Transactional: DB 재고 조건부 UPDATE + 주문 저장
  │ 예외 (EVENT_NOT_OPEN, DB 오류 등)
  ▼
Redis 재고 되돌리기 (INCRBY) → 예외를 그대로 던진다   ← 보상
```

| # | 방식 | Redis 차감 | 클래스 |
|:---:|---|---|---|
| ① | DECR | 먼저 줄이고, 음수면 되돌린다 | `RedisDecrOrderFacade` |
| ② | Lua | 확인과 차감을 스크립트 하나로 | `RedisLuaOrderFacade` |

- 공통 흐름(차감 → 주문 → 실패 시 보상)은 `RedisStockOrderFacade`(추상 클래스)에 있다.
- Redis 재고 키: `event:stock:{eventId}` (`RedisStockService`)

<br>

### 재고 적재: Redis에 재고를 미리 복사한다

```java
stockService.load(eventId);   // DB remaining_stock → SET event:stock:{eventId} 5
```

- 이벤트와 재고의 **원본은 DB**다. Redis에서 재고를 줄이려면 그 전에 DB 값을 Redis에 복사해 둬야 한다.

<br>

| 결정 | 이유 |
|---|---|
| 오픈 **전에** 미리 적재 | 선착순은 오픈 시각이 정해져 있어 미리 준비할 수 있다. 오픈 순간 100명이 동시에 "키 없음"을 보고 DB를 읽는 일이 없다. |
| 키가 없으면 주문 실패 (`STOCK_NOT_LOADED`, 503) | 적재를 빠뜨린 것이다. 요청이 DB에서 임의로 다시 채우면 진행 중인 주문과 값이 어긋날 수 있다. |

- 📌 운영에서 `load()`를 언제 부를지(오픈 전 스케줄러, 관리자 기능 등)는 이번 단계 범위 밖이다. 테스트는 이벤트를 만든 직후 부른다.

<br>

### ① DECR

```java
if (!stockService.exists(eventId)) throw STOCK_NOT_LOADED;

long remaining = stockService.decrement(eventId, 1);   // DECRBY
if (remaining < 0) {
    stockService.increment(eventId, 1);                // 너무 줄인 만큼 되돌린다
    throw OUT_OF_STOCK;
}
```

- `DECRBY`는 원자적이다. 두 요청이 같은 결과값을 받는 일은 없다. 결과가 0 이상인 요청은 정확히 재고 수만큼이다.
- 재고가 바닥난 뒤의 요청도 **일단 줄인다.** 그래서 값이 잠깐 음수가 되고, 그만큼 되돌려야 한다.

<br>

### ② Lua

```lua
local stock = redis.call('get', KEYS[1])
if not stock then return -2 end                           -- 적재 안 됨
if tonumber(stock) < tonumber(ARGV[1]) then return -1 end -- 재고 부족: 아무것도 바꾸지 않음
return redis.call('decrby', KEYS[1], ARGV[1])
```

- Redis는 스크립트를 실행하는 동안 **다른 명령을 끼워 넣지 않는다.** 확인과 차감이 원자적이다.
- 재고가 부족하면 값을 바꾸지 않는다. 음수가 되는 일이 없다.
- 💡 지금 스크립트는 같은 계정의 중복 요청도 함께 거른다 (참여자 SET 확인 후 차감). 계정당 이벤트 1회 제한을 붙이면서 추가했다. 자세한 내용은 [one-order-per-user.md](one-order-per-user.md) 3-3.

<br>

### DB 재고 차감: 조건부 UPDATE

| 결정 | 이유 |
|---|---|
| `stock-strategy=conditional-update` ([2단계 ③](02-db-lock.md)) | Redis를 통과한 요청(최대 5건)끼리도 DB에는 **동시에** 쓴다. 락이 없는 `no-lock`이면 DB 재고에 갱신 유실이 생길 수 있다. |
| | Redis 값이 어떤 이유로 틀려도 DB가 한 번 더 막는다 (방어선 2겹). |

<br>

### 설정: 필요한 프로퍼티와 생기는 빈

| 방식 | 필요한 프로퍼티 | 생기는 빈 | 호출하는 빈 | HTTP 진입점 (`kift.order.entry`) |
|---|---|---|---|---|
| ① DECR | `kift.order.redis-stock.enabled=true`<br>`kift.order.stock-strategy=conditional-update` | `RedisStockService`, `RedisDecrOrderFacade`, `ConditionalUpdateStockReserver` | `RedisDecrOrderFacade` | `redis-decr` |
| ② Lua | `kift.order.redis-stock.enabled=true`<br>`kift.order.stock-strategy=conditional-update` | `RedisStockService`, `RedisLuaOrderFacade`, `ConditionalUpdateStockReserver` | `RedisLuaOrderFacade` | `redis-lua` |

- `redis-stock.enabled=true`이면 `RedisStockService`와 **두 Facade가 함께** 생긴다(기본 `false`). Redis 주소는 `spring.data.redis.host/port`.
- 3단계 `redis-lock.enabled`와 같은 패턴이다. Redis 없이 띄우는 로컬 실행과 0~2단계 테스트에 영향을 주지 않는다.
ㅇ
<br>

## 3. 결과

[공통 테스트 조건](README.md#3-테스트-방법)으로 실행한 결과다. 재고 5개 이벤트에 100명이 동시에 요청했다.

### 정상 판매

| 방식 | 주문 | 성공 응답 | DB 재고 | 실제 차감 | Redis 재고 | 음수 되돌림 | |
|---|---:|---:|---:|---:|---:|---:|:---:|
| ① DECR | **5** | 5 | 0 | 5 | 0 | 95 | ✅ |
| ② Lua | **5** | 5 | 0 | 5 | 0 | – | ✅ |

<br>

```
[RedisDecr]  요청=100, 성공=5, 실패=95 {OUT_OF_STOCK=95}, 소요=1461ms | 주문 수=5, 남은 재고=0, 실제 차감=5, Redis 재고=0, 음수 되돌림=95, 보상=0
[RedisLua]   요청=100, 성공=5, 실패=95 {OUT_OF_STOCK=95}, 소요=202ms  | 주문 수=5, 남은 재고=0, 실제 차감=5, Redis 재고=0, 보상=0
```

- DECR은 재고가 없는 **95건 모두** 값을 음수로 내렸다가 되돌렸다. Redis 명령이 2번씩 더 나간 셈이다. Lua는 한 번도 음수가 되지 않았다.
- 실패한 95건은 모두 Redis에서 거절됐다. DB 트랜잭션에 들어간 요청은 5건뿐이다(보상 0).

<br>

### 보상: DB가 실패하면 Redis도 되돌린다

판매 시작 **전인** 이벤트를 적재하고 요청했다. Redis는 통과하지만 DB 트랜잭션에서 `EVENT_NOT_OPEN`으로 롤백된다.

| 방식 | 주문 | DB 재고 | Redis 재고 | 실패 내역 | 보상 | |
|---|---:|---:|---:|---|---:|:---:|
| ① DECR | 0 | 5 | **5** | `EVENT_NOT_OPEN` 7, `OUT_OF_STOCK` 93 | 7 | ✅ |
| ② Lua | 0 | 5 | **5** | `EVENT_NOT_OPEN` 5, `OUT_OF_STOCK` 95 | 5 | ✅ |

<br>

```
[RedisDecr 보상]  요청=100, 성공=0, 실패=100 {EVENT_NOT_OPEN=7, OUT_OF_STOCK=93}, 소요=234ms | 주문 수=0, 남은 재고=5, Redis 재고=5, 음수 되돌림=93, 보상=7
[RedisLua 보상]   요청=100, 성공=0, 실패=100 {EVENT_NOT_OPEN=5, OUT_OF_STOCK=95}, 소요=269ms | 주문 수=0, 남은 재고=5, Redis 재고=5, 보상=5
```

- 끝난 뒤 Redis 재고가 **5로 복구**됐다. DB와 같다.

<br>

> ⚠️ **일시적 품절**: 주문이 한 건도 없었는데 93~95건이 `OUT_OF_STOCK`을 받았다. 먼저 통과한 요청들이 DB 트랜잭션을 도는 동안 Redis 재고가 잠깐 0이었기 때문이다. 보상이 끝나면 재고는 돌아오지만, 그 사이의 요청은 "품절"로 거절된다. DB 실패가 잦으면 **팔 수 있는데도 거절하는** 요청이 생긴다.

<br>

- 4단계 테스트만 두 번, 전체 테스트로 한 번, 모두 세 번 실행했다. 정상 판매는 두 방식 모두 세 번 다 주문 5건, Redis 재고 0이었다.
- 보상 테스트의 `EVENT_NOT_OPEN` 수는 DECR이 5 → 7 → 6, Lua가 5 → 5 → 5였다. 첫 5건이 보상된 뒤 남아 있던 요청이 복구된 재고를 다시 가져간 경우가 있었다. 세 번 모두 Redis 재고는 5로 돌아왔다.
- `STOCK_NOT_LOADED`: 적재하지 않은 이벤트에 요청 10건을 보내면 모두 이 코드로 실패하고, Redis 키도 생기지 않는다(Lua 테스트).

<br>

<details>
<summary>소요 시간은?</summary>

- Lua 정상 판매는 163 → 202 → 224ms였다. 3단계 Redis 락(2~3초)보다 한 자릿수 짧다.
- DECR은 363 → 1461 → 263ms였다. 1461ms는 그 컨텍스트의 첫 테스트(JVM 워밍업)였다.
- 다른 단계와 마찬가지로 방식 비교에는 쓰지 않는다. 처리량 비교는 마지막 부하 테스트 단계에서 한다.

</details>

<br>

## 4. 동작 원리

### 3단계 락과 무엇이 다른가

| 항목 | 3단계 Redis 락 | 4단계 Redis 원자 연산 |
|---|---|---|
| Redis에 두는 것 | 락 (누가 들어갈 차례인지) | **재고 숫자** |
| 같은 이벤트 요청 | 락 안에서 하나씩 | 서로 기다리지 않는다 |
| 재고가 없는 요청 | 락을 잡고 DB를 확인한 뒤 거절 | **Redis에서 바로** 거절 |
| DB 트랜잭션 수 | 100 | 5 (+ 실패 시 보상 대상) |
| 재고의 원본 | DB 하나 | DB + Redis 사본 |

<br>

### DECR vs Lua

| 항목 | ① DECR | ② Lua |
|---|---|---|
| 확인과 차감 | 먼저 줄이고 결과로 판단 | 스크립트 안에서 확인 후 차감 |
| 재고 소진 뒤 요청 | 음수로 내렸다가 되돌림 (95건) | 값을 바꾸지 않음 |
| Redis 명령 (거절 1건) | `EXISTS` + `DECRBY` + `INCRBY` | `EVALSHA` 1번 |
| 키가 없을 때 | `DECR`이 0에서 시작해 **-1 키를 만든다** → `EXISTS`로 먼저 막음 | `-2` 반환, 키를 만들지 않음 |
| 원자성의 빈틈 | `EXISTS`와 `DECRBY` 사이 (그 사이에 키가 지워지면 음수 키) | 없음 |
| 음수 구간 | 모니터링이 잘못된 재고(음수)를 볼 수 있다 | 없음 |

- 💡 DECR도 결과만 보면 정확하다. 다만 "줄인 뒤 되돌리는" 구조라 생기는 빈틈을 코드로 막아야 한다. Lua는 그 판단을 Redis 안으로 옮긴다.

<br>

### 보상은 왜 필요하고, 언제 부족한가

Redis 차감과 DB 트랜잭션은 **하나의 트랜잭션이 아니다.** DB가 롤백돼도 Redis는 자동으로 되돌아가지 않는다. 그래서 Facade가 예외를 잡아 직접 `INCRBY`로 되돌린다.

| 상황 | 결과 |
|---|---|
| DB 트랜잭션 예외 (판매 기간 아님, DB 오류) | ✅ 보상 실행. Redis와 DB가 다시 같아진다. |
| Redis 차감 뒤 DB 커밋 전에 **서버가 죽음** | ⚠️ 보상이 실행되지 않는다. Redis 재고가 **1 적은 채** 남는다. |
| DB 커밋 후 응답 전에 서버가 죽음 | ✅ 주문과 두 재고가 모두 반영돼 있다. |

- 서버가 죽는 경우에도 **초과 판매는 생기지 않는다.** Redis가 DB보다 적게 보는 쪽이라 **덜 파는** 방향이다.
- 이 차이를 맞추려면 Redis 재고를 DB 기준(총재고 − 유효 주문 수)으로 다시 맞추는 **대사 작업**이 필요하다. 이번 단계에서는 구현하지 않았다.

<br>

## 5. 한계와 다음 단계

### 현재 방식의 한계

- ⚠️ **두 곳의 재고**: 적재, 보상, 대사를 모두 챙겨야 한다. 하나라도 빠지면 Redis와 DB가 어긋난다.
- ⚠️ **일시적 품절**: DB 트랜잭션이 도는 동안 Redis 재고가 미리 줄어 있다. DB가 실패하면 그 사이의 요청은 팔 수 있었는데도 거절된다.
- ⚠️ **서버 장애 시 재고 손실**: 보상 전에 서버가 죽으면 Redis 재고가 줄어든 채 남는다 (덜 파는 쪽).
- ⚠️ **Redis 장애**: Redis가 죽으면 주문을 받을 수 없다 (3단계와 같음).
- ⚠️ **적재 시점**: 운영에서 `load()`를 언제 부를지 아직 정하지 않았다.

<br>

### 다음 단계: 부하 테스트 먼저

재고가 1~10개라서 4단계로 기능은 충분하다. 대기열이나 Kafka는 **측정된 병목이 있을 때만** 넣는다.

- [ ] [부하 테스트 계획](benchmark-plan.md)대로 방식별 처리량, 응답 시간, 병목을 측정한다.
- [ ] 결과를 계획 문서의 판단 기준에 대입해 5단계(입장 대기열, Kafka 비동기 저장, 또는 도입 안 함)를 정한다.

<br>

## 6. 관련 코드

공통 코드는 [README](README.md#4-공통-코드)에 있다.

| 파일 | 역할 |
|---|---|
| `order/redis/RedisStockService` | Redis 재고 적재(`load`), DECRBY/INCRBY, Lua 차감, 참여자 SET (`tryReserveByLua`, `release`) |
| `order/facade/RedisStockOrderFacade` | 공통 흐름: Redis 차감 → 주문 → 실패 시 보상 |
| `order/facade/RedisDecrOrderFacade` | ① DECR + 음수 되돌림 |
| `order/facade/RedisLuaOrderFacade` | ② Lua 스크립트 |
| `order/service/OrderService` | `ORDER_QUANTITY`를 public으로 (Facade가 같은 수량을 쓴다) |
| `order/exception/OrderErrorCode` | `STOCK_NOT_LOADED` 추가 |
| `test/.../order/concurrency/support/RedisContainerTestSupport` | `redis-stock.enabled=true` 추가 |
| `test/.../order/concurrency/stage4/RedisDecrOrderConcurrencyTest` | ① 정상 판매 + 보상 |
| `test/.../order/concurrency/stage4/RedisLuaOrderConcurrencyTest` | ② 정상 판매 + 보상 + 적재 누락 |
