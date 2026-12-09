# 선착순 이벤트 재고 선점: 동시성 제어 단계별 정리

> 요청이 한꺼번에 몰려도 **재고 수만큼만 주문이 생기도록**, 재고 선점 방식을 단계별로 구현하고 비교한다.

| 단계 | 방식 | 문서 | 결과 |
|:---:|---|---|---|
| 0 | 동시성 처리 없음 (문제 재현) | [00-no-lock.md](00-no-lock.md) | ❌ 재고 5개에 주문 50건 |
| 1 | synchronized / ReentrantLock | [01-synchronized.md](01-synchronized.md) | ❌ 트랜잭션 안: 주문 46건<br>✅ Facade: 5건<br>❌ 서버 2대: 10건 |
| 2 | DB 락 (비관적 락 → 낙관적 락 → 조건부 UPDATE) | [02-db-lock.md](02-db-lock.md) | ✅ 세 방식 모두 5건<br>(낙관적 락 재시도 21회) |
| 3 | Redis 분산 락 (Lettuce → Redisson) | [03-redis-lock.md](03-redis-lock.md) | ✅ 두 방식 모두 5건<br>✅ 서버 2대: 5건 |
| 4 | Redis 원자 연산 (DECR → Lua) | [04-redis-atomic.md](04-redis-atomic.md) | ✅ 두 방식 모두 5건<br>(재고 없는 95건은 DB에 가지 않음) |
| 5 | 대기열 / Kafka 비동기 처리 등 | — | ⏸ 보류 (부하 테스트 후 결정) |
| 부하 테스트 | k6로 방식별 TPS·응답 시간·병목 비교 | [benchmark-plan.md](benchmark-plan.md) (계획) | 미실행 |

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
 └─ OrderService.create()                 ── @Transactional ──┐
     ├─ ① StockReserver.reserve()   재고 선점 (단계마다 교체)       │
     ├─ ② event.isOpen()            판매 기간 확인                 │ 하나의 트랜잭션
     └─ ③ OrderEntity.pending()     PENDING 주문 저장 (1분 후 만료) │
                                                        ──────┘
```

| 결정 | 이유 |
|---|---|
| 재고 선점을 `StockReserver` 인터페이스로 분리 | 단계마다 **구현체만 바꾸고** 주문 흐름과 테스트는 그대로 재사용한다. |
| 재고 차감과 주문 저장을 한 트랜잭션으로 | 중간에 실패하면 **재고 차감도 함께 롤백**된다. |
| 사용자 존재 확인을 다시 하지 않음 | JWT 필터가 요청마다 DB로 이미 확인한다. 가장 바쁜 경로에 쿼리를 늘리지 않는다. |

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
| `event/entity/EventEntity` | `isOpen`, `hasStock`, `decreaseStock` |
| `test/.../order/concurrency/support/MySqlContainerTestSupport` | 테스트용 MySQL 컨테이너 |
| `test/.../order/concurrency/support/ConcurrencyRunner` | 동시 요청 실행·집계 |
