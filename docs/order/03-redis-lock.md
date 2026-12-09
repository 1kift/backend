# 3단계: Redis 분산 락 (Lettuce 스핀 락 → Redisson)

> **한 줄 요약**
> 
> 락을 **Redis에** 두면 서버 2대에서도 정확히 5건이다. 1단계에서는 같은 조건에서 10건이었다. Lettuce 스핀 락은 SET 명령을 **2천 번 넘게** 보냈고, Redisson은 기다리는 동안 명령을 반복해서 보내지 않는다.

<br>

| 구분 | 내용 |
|---|---|
| 🎯 목표 | 모든 서버가 공유하는 Redis에 락을 두고, 락을 기다리는 동안 DB 커넥션을 쓰지 않는다. |
| ✅ 결과 | Lettuce, Redisson 모두 서버 1대와 서버 2대에서 주문 5건, 남은 재고 0. |
| ⚠️ 한계 | 같은 이벤트의 요청은 여전히 하나씩 처리된다. Redis라는 의존 서비스가 하나 늘었다. |
| ➡️ 다음 | 4단계: 락 없이 **재고 자체를 Redis에서** 원자적으로 줄인다. |

<br>

## 1. 이전 단계의 문제

- [1단계](01-synchronized.md) JVM 락은 **서버 2대면 주문 10건**이 됐다.
- [2단계](02-db-lock.md) DB 락은 정확했다. 하지만 모든 요청이 **재고 row 하나**에 몰린다. 비관적 락과 조건부 UPDATE는 락을 기다리는 동안 **DB 커넥션을 잡고** 있다.

➡️ 1단계의 Facade 구조(락 → 트랜잭션 → 커밋 → 해제)를 그대로 쓰고, **락 저장소만 Redis로** 옮긴다.

<br>

## 2. 구현

| # | 방식 | 대기 방식 | 클래스 |
|:---:|---|---|---|
| ① | Lettuce `SET NX PX` | 스핀 (20ms마다 다시 시도) | `LettuceSpinLockOrderFacade` |
| ② | Redisson `RLock` | pub/sub 알림 | `RedissonLockOrderFacade` |

- 두 방식 모두 재고 차감은 `no-lock`(0단계 코드)이다. 동시성은 Facade의 락이 책임진다.
- 락 키: `order:lock:{eventId}` (이벤트별 락)
- 대기 시간: 1단계와 같은 `kift.order.lock-wait-timeout`(기본 `5s`). 넘기면 `ORDER_LOCK_TIMEOUT`(503).

<br>

### ① Lettuce 스핀 락

```java
// 획득: 키가 없을 때만 저장 (SET key token NX PX 5000)
while (!redis.opsForValue().setIfAbsent(key, token, leaseTime)) {
    if (대기 시간 초과) throw ORDER_LOCK_TIMEOUT;
    Thread.sleep(spinInterval);                     // 20ms
}
try {
    return orderService.create(userId, eventId);    // 커밋까지 끝난 뒤
} finally {
    redis.execute(UNLOCK_SCRIPT, key, token);       // 내 토큰일 때만 DEL
}
```

```lua
-- UNLOCK_SCRIPT
if redis.call('get', KEYS[1]) == ARGV[1] then
    return redis.call('del', KEYS[1])
end
return 0
```

| 결정 | 이유 |
|---|---|
| TTL(`PX`, 기본 `5s`) | 락을 잡은 서버가 죽어도 락이 영원히 남지 않는다. |
| 값으로 요청별 **토큰**(UUID) | TTL이 끝난 뒤 다른 요청이 잡은 락을 내가 지우지 않게 한다. |
| 해제는 **Lua** | `GET` 후 `DEL`은 두 명령 사이에 락 주인이 바뀔 수 있다. Lua 스크립트는 Redis에서 한 번에 실행된다. |

- 프로퍼티: `kift.order.lock-lease-time`(기본 `5s`), `kift.order.lock-spin-interval`(기본 `20ms`)

<br>

### ② Redisson

```java
RLock lock = redissonClient.getLock("order:lock:" + eventId);
if (!lock.tryLock(waitTimeout, MILLISECONDS)) throw ORDER_LOCK_TIMEOUT;   // leaseTime 없음 → watchdog
try {
    return orderService.create(userId, eventId);
} finally {
    if (lock.isHeldByCurrentThread()) lock.unlock();
}
```

- **pub/sub 대기**: 락이 풀리면 Redis 채널로 알림을 받고 그때 다시 시도한다. 기다리는 동안 명령을 반복해서 보내지 않는다.
- **watchdog**: leaseTime을 주지 않으면, 락을 잡고 있는 동안 Redisson이 TTL을 주기적으로 연장한다. 트랜잭션이 길어져도 락이 먼저 풀리지 않는다. 서버가 죽으면 연장이 멈추고 결국 풀린다.
- **해제 안전성**: 락 주인을 클라이언트 ID와 스레드 ID로 확인한다. ①의 토큰 + Lua를 라이브러리가 대신 해 준다.

<br>

### 설정: 필요한 프로퍼티와 생기는 빈

| 방식 | 필요한 프로퍼티 | 생기는 빈 | 호출하는 빈 |
|---|---|---|---|
| ① Lettuce 스핀 락 | `kift.order.redis-lock.enabled=true` | `LettuceSpinLockOrderFacade`, `NoLockStockReserver` | `LettuceSpinLockOrderFacade` |
| ② Redisson | `kift.order.redis-lock.enabled=true` | `RedissonClient`(`RedissonConfig`), `RedissonLockOrderFacade`, `NoLockStockReserver` | `RedissonLockOrderFacade` |

- 공통: `kift.order.stock-strategy`는 기본값 `no-lock` 그대로 둔다. Redis 주소는 `spring.data.redis.host/port`.
- 조정용: `kift.order.lock-wait-timeout`(기본 `5s`, ①②), `kift.order.lock-lease-time`(기본 `5s`, ①), `kift.order.lock-spin-interval`(기본 `20ms`, ①)
- 플래그 하나로 Lettuce Facade, Redisson Facade, `RedissonClient`가 **함께** 생긴다.

<br>

### 설정을 이렇게 나눈 이유

| 결정 | 이유 |
|---|---|
| `kift.order.redis-lock.enabled=true`일 때만 Redis 락 빈 생성 | Redisson은 빈을 만들 때 **바로 Redis에 연결**한다. 조건이 없으면 Redis 없이 띄우는 로컬 실행이나 0~2단계 테스트가 시작되지 않는다. |
| Redisson **core** + `RedissonConfig`에서 빈 직접 생성 | Spring Boot starter는 Spring Data 버전별 모듈에 묶여 있다. Boot 4.1 호환이 확실하지 않아 core만 쓴다. |
| Redis 주소는 `spring.data.redis.host/port` | Lettuce와 Redisson이 같은 설정을 쓴다. server-chat과 같은 Redis다. |

<br>

> 📌 컨트롤러는 아직 `OrderService`를 그대로 호출한다. 운영 경로에 어떤 방식을 쓸지는 아직 정하지 않았다.

<br>

## 3. 결과

[공통 테스트 조건](README.md#3-테스트-방법)으로 실행한 결과다. 재고 5개 이벤트에 100명이 동시에 요청했다.

| 방식 | 주문 | 성공 응답 | 남은 재고 | 실제 차감 | SET NX 시도 | |
|---|---:|---:|---:|---:|---:|:---:|
| ① Lettuce 스핀 락 | **5** | 5 | 0 | 5 | 2177 | ✅ |
| ① Lettuce, **서버 2대** | **5** | 5 | 0 | 5 | 2756 | ✅ |
| ② Redisson | **5** | 5 | 0 | 5 | – | ✅ |
| ② Redisson, **서버 2대** | **5** | 5 | 0 | 5 | – | ✅ |

<br>

```
[Lettuce]       요청=100, 성공=5, 실패=95 {OUT_OF_STOCK=95}, 소요=2546ms | 주문 수=5, 남은 재고=0, 실제 차감=5, SET NX 시도=2177
[Lettuce x2]    요청=100, 성공=5, 실패=95 {OUT_OF_STOCK=95}, 소요=4113ms | 주문 수=5, 남은 재고=0, 실제 차감=5, SET NX 시도=2756
[Redisson]      요청=100, 성공=5, 실패=95 {OUT_OF_STOCK=95}, 소요=3107ms | 주문 수=5, 남은 재고=0, 실제 차감=5
[Redisson x2]   요청=100, 성공=5, 실패=95 {OUT_OF_STOCK=95}, 소요=2996ms | 주문 수=5, 남은 재고=0, 실제 차감=5
```

- 3단계 테스트만 두 번, 전체 테스트로 한 번, 모두 세 번 실행했다. 네 경우 모두 세 번 다 주문 5건이었다.
- SET NX 시도 수는 실행마다 달랐다. 서버 1대는 2693 → 2177 → 1897, 서버 2대는 3071 → 2756 → 2358이었다.
- 테스트가 끝난 뒤 락 키(`order:lock:{eventId}`)가 남아 있지 않은 것도 단언했다.
- `ORDER_LOCK_TIMEOUT`은 한 번도 나오지 않았다.
- 소요 시간은 실행 순서(JVM 워밍업)에 따라 흔들려서 방식 간 비교에 쓰지 않는다. 처리량 비교는 마지막 부하 테스트 단계에서 한다.

<br>

> ⚠️ Lettuce 서버 2대는 첫 실행에서 4791ms가 걸렸다. 대기 상한 5초에 가깝다. 요청이 더 많거나 트랜잭션이 더 길면 `ORDER_LOCK_TIMEOUT`으로 실패하는 요청이 생길 수 있다. 락 안에서 **모든 요청이 하나씩** 처리되기 때문이다 (재고가 없는 95건도 락을 잡고 확인한다).

<br>

<details>
<summary>"서버 2대"는 어떻게 테스트했나</summary>

- 1단계와 같이 Facade를 `new`로 **두 개** 만들어 요청을 짝수/홀수 번호로 나눠 보냈다.
- Lettuce: 두 Facade가 같은 Redis에 연결된다.
- Redisson: 서버마다 `RedissonClient`도 **따로** 만들었다. 클라이언트 ID가 달라서 실제 서버 2대와 같다.
- DB와 Redis는 공유한다 (실제 구성과 같다).

</details>

<br>

## 4. 동작 원리

### 왜 서버 2대에서도 되나?

| | 1단계 ReentrantLock | 3단계 Redis 락 |
|---|---|---|
| 락이 있는 곳 | 각 서버의 JVM 메모리 | Redis 한 곳 |
| 서버 2대 | 서버마다 한 요청씩, **동시에 2개** 진입 | 전체에서 **1개**만 진입 |
| 결과 | ❌ 주문 10건 | ✅ 주문 5건 |

<br>

### 2단계 DB 락과 무엇이 다른가

| 항목 | 2단계 비관적 락 | 3단계 Redis 락 |
|---|---|---|
| 락 위치 | 재고 row (트랜잭션 안) | Redis 키 (트랜잭션 **바깥**) |
| 기다리는 동안 DB 커넥션 | 잡고 기다린다 | **쓰지 않는다** (락을 잡은 뒤에 트랜잭션 시작) |
| 락 해제 | 커밋 때 자동 | 애플리케이션이 직접 (`finally`) |
| 추가 인프라 | 없음 | Redis |

<br>

### Lettuce vs Redisson

| 항목 | ① Lettuce 스핀 락 | ② Redisson |
|---|---|---|
| 기다리는 방식 | 20ms마다 `SET NX` 반복 | pub/sub 알림을 받고 재시도 |
| Redis 부하 | 요청 100건에 SET **약 2천~3천 번** | 대기 중 반복 명령 없음 |
| 락 만료 | 고정 TTL 5초 | watchdog이 자동 연장 |
| 트랜잭션이 TTL보다 길면 | ⚠️ 락이 먼저 풀려 다른 요청이 들어온다 | ✅ 연장되므로 안전 |
| 해제 안전성 | 직접 구현 (토큰 + Lua) | 라이브러리가 처리 |
| 의존성 | `spring-boot-starter-data-redis`만 | `redisson` 추가 |

<br>

> 💡 SET NX 시도가 많은 이유: 요청 100건이 락을 기다리는 2~4초 동안 각자 20ms마다 시도한다. 스핀 간격을 줄이면 반응은 빨라지지만 시도 수가 더 늘어난다.

<br>

## 5. 한계와 다음 단계

### 현재 방식의 한계

- ⚠️ **여전히 직렬화**: 같은 이벤트의 요청은 Redis 락 안에서 **하나씩** 처리된다. 재고가 없는 요청도 락을 잡은 뒤에야 `OUT_OF_STOCK`을 받는다.
- ⚠️ **Redis 장애**: Redis가 죽으면 주문을 받을 수 없다. 단일 Redis 기준이다. Redlock 같은 다중 노드 락은 다루지 않았다.
- ⚠️ **두 저장소**: 락은 Redis, 재고는 DB에 있다. 락이 풀린 뒤에도 커밋이 끝나 있어야 한다는 순서(Facade)에 정확성이 달려 있다.
- ⚠️ **실수하기 쉬움**: Facade를 거치지 않고 `OrderService`를 바로 호출하면 락이 무력화된다 (1단계와 같음).

<br>

### 4단계에서 할 일: Redis 원자 연산

- [ ] 락을 잡지 않고 **재고 자체를 Redis에서** 줄인다 (`DECR`).
- [ ] 재고 확인과 차감을 **Lua 스크립트** 하나로 원자적으로 처리한다.
- [ ] Redis 재고와 DB 재고·주문을 어떻게 맞출지 정한다.

<br>

## 6. 관련 코드

공통 코드는 [README](README.md#4-공통-코드)에 있다.

| 파일 | 역할 |
|---|---|
| `order/facade/LettuceSpinLockOrderFacade` | ① SET NX 스핀 락 + 토큰 확인 해제(Lua) |
| `order/facade/RedissonLockOrderFacade` | ② Redisson RLock (pub/sub, watchdog) |
| `order/config/RedissonConfig` | `RedissonClient` 빈 (`redis-lock.enabled=true`일 때만) |
| `server-api/build.gradle` | `spring-boot-starter-data-redis`, `redisson` 추가 |
| `application.yaml` | `spring.data.redis.host/port` 추가 |
| `test/.../order/concurrency/support/RedisContainerTestSupport` | MySQL + Redis 컨테이너 |
| `test/.../order/concurrency/stage3/LettuceSpinLockOrderConcurrencyTest` | ① 테스트 + 서버 2대 |
| `test/.../order/concurrency/stage3/RedissonLockOrderConcurrencyTest` | ② 테스트 + 서버 2대 |
