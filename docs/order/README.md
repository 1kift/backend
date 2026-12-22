# 선착순 이벤트 재고 선점: 동시성 제어 단계별 정리

> 요청이 한꺼번에 몰려도 **재고 수만큼만 주문이 생기도록**, 재고 선점 방식을 단계별로 구현하고 비교한다.

| 단계 | 방식 | 문서 | 결과 |
|:---:|---|---|---|
| 0 | 동시성 처리 없음 (문제 재현) | [00-no-lock.md](00-no-lock.md) | ❌ 재고 5개에 주문 50건 |
| 1 | synchronized / ReentrantLock | [01-synchronized.md](01-synchronized.md) | ❌ 트랜잭션 안: 주문 46건<br>✅ Facade: 5건<br>❌ 서버 2대: 10건 |
| 2 | DB 락 (비관적 락 → 낙관적 락 → 조건부 UPDATE) | [02-db-lock.md](02-db-lock.md) | ✅ 세 방식 모두 5건<br>(낙관적 락 재시도 21회) |
| 3 | Redis 분산 락 (Lettuce → Redisson) | [03-redis-lock.md](03-redis-lock.md) | ✅ 두 방식 모두 5건<br>✅ 서버 2대: 5건 |
| 4 | Redis 원자 연산 (DECR → Lua) | [04-redis-atomic.md](04-redis-atomic.md) | ✅ 두 방식 모두 5건<br>(재고 없는 95건은 DB에 가지 않음) |
| 5 | 대기열 / Kafka 비동기 처리 등 | [99-benchmark.md](99-benchmark.md#8-5단계-결정-도입하지-않는다) | ⏸ 도입하지 않음 (1000명까지 필요한 병목이 없었다) |
| 부하 테스트 | k6로 2~4단계 9개 방식을 500명/1000명 동시 요청에서 비교 | [99-benchmark.md](99-benchmark.md) (결과)<br>[benchmark-plan.md](benchmark-plan.md) (계획)<br>[bench/README.md](../../bench/README.md) (실행) | ✅ 최종 선택: **낙관적 락 + 재시도** (1000명 p95 320ms 이하) |

<br>

## 1. 상황

- 특정 시간(예: 14:00:00)에 오픈하는 **1000원 선착순 이벤트**이고, 재고는 **5개**다.
- 오픈 순간 구매 요청이 한꺼번에 몰린다.
- 구매에 성공하면 재고를 1개 선점하고 **결제 대기(`PENDING`) 주문**을 만든다.

**요구사항은 하나다. 재고보다 많은 주문이 생기면 안 된다.**

> 💡 **선착순의 기준**
> 버튼을 누른 시각이 아니라 **재고 차감에 먼저 성공한 순서**다.
> 요청이 서버에 도착하는 순서는 네트워크 상태에 따라 매번 달라지기 때문이다.

<br>

## 2. 주문 생성 구조

```
POST /api/v1/orders
 └─ OrderController → OrderCreator   (kift.order.entry로 선택: OrderService 또는 Facade)
     └─ OrderService.create()                 ── @Transactional ──┐
         ├─ ① StockReserver.reserve()   재고 선점 (단계마다 교체)       │
         ├─ ② event.isOpen()            판매 기간 확인                 │ 하나의 트랜잭션
         └─ ③ OrderEntity.pending()     PENDING 주문 저장 (1분 후 만료) │
                                                            ──────┘
```

| 결정 | 이유 |
|---|---|
| 재고 선점을 `StockReserver` 인터페이스로 분리 | 단계마다 **구현체만 바꾸고** 주문 흐름과 테스트는 그대로 재사용한다. |
| 진입점을 `OrderCreator` 인터페이스로 분리 | Facade 방식도 HTTP 경로로 측정할 수 있다 (부하 테스트). 기본값 `service`는 `OrderService`를 바로 호출한다. |
| 재고 차감과 주문 저장을 한 트랜잭션으로 | 중간에 실패하면 **재고 차감도 함께 롤백**된다. |
| 사용자 존재 확인을 다시 하지 않음 | JWT 필터가 요청마다 DB로 이미 확인한다. 가장 바쁜 경로에 쿼리를 늘리지 않는다. |
| 결제 없이 만료된 주문은 스케줄러가 `EXPIRED` + 재고 복구 | 선점한 재고가 돌아오지 않으면 "품절인데 아무도 안 산" 상태가 된다. 자세한 내용은 [expiration-plan.md](expiration-plan.md). |
| 계정 하나는 이벤트 하나에 유효한 주문을 1건만 | 같은 계정이 여러 PC에서 동시에 눌러도 DB 유니크 제약이 막는다. 만료되면 다시 주문할 수 있다. 자세한 내용은 [one-order-per-user.md](one-order-per-user.md). |

<br>

## 3. 테스트 방법

모든 단계를 같은 조건으로 테스트해서 결과를 비교한다.

| 항목 | 설정 |
|---|---|
| DB | 실제 MySQL 8.0 (Testcontainers) |
| Redis | Redis 7.4 (Testcontainers, 3단계부터) |
| 시나리오 | 재고 5개 이벤트에 **사용자 100명이 동시에** 구매 요청 |
| 동시 실행 | 스레드 32개가 `CountDownLatch`에서 대기하다 한 번에 출발 |
| 커넥션 풀 | HikariCP 기본값 10개 |
| 집계 | 성공 수, 실패 수(에러 코드별), 소요 시간 |
| ✅ 정상 기준 | 주문 5건, 남은 재고 0, 성공 응답 5 |

<details>
<summary>테스트 환경을 이렇게 구성한 이유</summary>

- **H2 대신 MySQL을 쓴 이유**: H2는 락과 격리 수준 동작이 MySQL과 다르다. 개발 DB에도 영향을 주지 않는다.
- **`@DynamicPropertySource`를 쓴 이유**: 프로젝트의 `JpaConfig`가 `spring.datasource.jdbc-url`을 직접 읽는 커스텀 DataSource라서 `@ServiceConnection`이 적용되지 않는다.
- **테스트에 `@Transactional`을 붙이지 않은 이유**: 붙이면 테스트 데이터가 커밋되지 않아 다른 스레드가 볼 수 없다.

</details>

<br>

## 4. 공통 코드

| 파일 | 역할 |
|---|---|
| `order/stock/StockReserver` | 재고 선점 전략 인터페이스. 구현체는 `kift.order.stock-strategy`로 하나만 등록한다 (기본값 `no-lock`). |
| `order/service/OrderService` | 주문 생성 (재고 선점 + 주문 저장) |
| `order/service/OrderCreator` | 주문 생성 진입점 인터페이스. `OrderService`와 모든 Facade가 구현한다. |
| `order/config/OrderEntryConfig` | `kift.order.entry`로 컨트롤러가 쓸 구현을 고른다 (기본값 `service`). |
| `order/expire/OrderExpirationService` | 만료 주문 하나를 `EXPIRED`로 바꾸고 DB 재고 복구 (주문 row 락 + 상태 확인) |
| `order/expire/OrderExpirationScheduler` | 만료 시각이 지난 `PENDING` 주문을 주기적으로 처리하고, 4단계면 Redis 재고도 복구 (`kift.order.expiration.enabled`, 기본 `true`) |
| `event/entity/EventEntity` | `isOpen`, `hasStock`, `decreaseStock` |
| `test/.../order/concurrency/support/MySqlContainerTestSupport` | 테스트용 MySQL 컨테이너 |
| `test/.../order/concurrency/support/ConcurrencyRunner` | 동시 요청 실행·집계 |

<br>

## 5. 방식 선택: 프로퍼티

단계와 방식은 프로퍼티로 고른다. 코드를 바꾸지 않고 설정만 바꿔서 방식을 오간다.

| 프로퍼티 | 고르는 것 | 기본값 |
|---|---|---|
| `kift.order.stock-strategy` | `OrderService` 트랜잭션 안의 DB 재고 차감 (`StockReserver` 구현체) | `no-lock` |
| `kift.order.entry` | HTTP 요청(`OrderController`)이 호출할 구현 (`OrderCreator`: `OrderService` 또는 Facade) | `service` |
| `kift.order.redis-lock.enabled` | 3단계 Redis 락 빈(Lettuce/Redisson Facade, `RedissonClient`) 생성 | `false` |
| `kift.order.redis-stock.enabled` | 4단계 Redis 재고 빈(`RedisStockService`, DECR/Lua Facade) 생성 | `false` |

<br>

### 단계·방식별 설정

| 단계 | 방식 | `stock-strategy` | `entry` | Redis 플래그 |
|:---:|---|---|---|---|
| 0 | 동시성 처리 없음 | `no-lock` | `service` | - |
| 1 | 트랜잭션 안 synchronized | `synchronized` | `service` | - |
| 1 | Facade synchronized | `no-lock` | `synchronized` | - |
| 1 | ReentrantLock | `no-lock` | `reentrant-lock` | - |
| 2 | 비관적 락 | `pessimistic` | `service` | - |
| 2 | 낙관적 락 + 재시도 | `optimistic` | `optimistic-retry` | - |
| 2 | 조건부 UPDATE | `conditional-update` | `service` | - |
| 3 | Lettuce 스핀 락 | `no-lock` | `lettuce` | `redis-lock.enabled=true` |
| 3 | Redisson | `no-lock` | `redisson` | `redis-lock.enabled=true` |
| 4 | Redis DECR | `conditional-update` | `redis-decr` | `redis-stock.enabled=true` |
| 4 | Redis Lua | `conditional-update` | `redis-lua` | `redis-stock.enabled=true` |

- `entry`는 **HTTP 경로만** 고른다. 동시성 테스트는 Facade와 `OrderService`를 직접 주입하고, `@TestPropertySource`로 `stock-strategy`와 Redis 플래그만 정한다.
- `entry`와 `stock-strategy`의 조합은 검증하지 않는다. 위 표대로 맞춘다. (예: `optimistic-retry`인데 `no-lock`이면 버전 충돌이 없어 재시도가 일어나지 않는다.)
- `entry`에 필요한 빈이 없거나(Redis 플래그 누락) 알 수 없는 값이면 기동할 때 실패한다.
- 대기 시간, 재시도 횟수 같은 조정용 프로퍼티는 각 단계 문서의 "설정" 절에 있다.

<br>

```bash
# 예: 4단계 Lua로 실행
./gradlew :server-api:bootRun --args='--kift.order.stock-strategy=conditional-update --kift.order.entry=redis-lua --kift.order.redis-stock.enabled=true'
```