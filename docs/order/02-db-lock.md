# 2단계: DB 락 (비관적 락 → 낙관적 락 → 조건부 UPDATE)

> **한 줄 요약**
> 
> 락을 **DB에** 맡기면 서버 대수와 상관없이 정확히 5건이 된다. 세 방식 모두 성공했다. 다만 모든 요청이 **재고 row 하나**에 몰린다.

<br>

| 구분 | 내용 |
|---|---|
| 🎯 목표 | 모든 서버가 공유하는 DB(InnoDB)에서 재고 차감을 직렬화한다. |
| ✅ 결과 | 비관적 락, 낙관적 락, 조건부 UPDATE 모두 주문 5건, 남은 재고 0. |
| ⚠️ 한계 | 같은 이벤트의 요청이 재고 row 하나에서 경쟁한다. 부하가 전부 DB로 간다. |
| ➡️ 다음 | 3단계: 락을 **Redis**로 옮겨 DB 밖에서 제어한다. |

<br>

## 1. 이전 단계의 문제

[1단계](01-synchronized.md)의 Facade + JVM 락은 서버 1대에서는 5건이었다.
하지만 **서버 2대면 주문 10건**이 됐다. 락이 JVM 메모리 안에만 있기 때문이다.

➡️ 모든 서버가 이미 공유하고 있는 곳, **DB에서** 동시성을 제어한다.

<br>

## 2. 구현

세 가지 방식을 `StockReserver` 구현체로 추가했다. 주문 흐름(`OrderService`)은 그대로다.

| # | 방식 | 핵심 쿼리 | 클래스 | `stock-strategy` |
|:---:|---|---|---|---|
| ① | 비관적 락 | `SELECT ... FOR UPDATE` | `PessimisticLockStockReserver` | `pessimistic` |
| ② | 낙관적 락 | `UPDATE ... WHERE stock_version = ?` + 재시도 | `OptimisticLockStockReserver` + `OptimisticRetryOrderFacade` | `optimistic` |
| ③ | 조건부 UPDATE | `UPDATE ... WHERE remaining_stock >= ?` | `ConditionalUpdateStockReserver` | `conditional-update` |

<br>

### ① 비관적 락

```java
EventEntity event = eventRepository.findForUpdateByEventId(eventId);   // SELECT ... FOR UPDATE
if (!event.hasStock(quantity)) throw OUT_OF_STOCK;
event.decreaseStock(quantity);                                          // 커밋 때 UPDATE
```

- 이벤트 수정·삭제용으로 이미 있던 `findForUpdateByEventId`(`PESSIMISTIC_WRITE`)를 재사용했다.
- 코드는 0단계와 거의 같다. **조회 쿼리 하나만** 바뀌었다.

<br>

### ② 낙관적 락

```java
EventEntity event = eventRepository.findByEventId(eventId);            // 락 없이 읽기 (재고 s, 버전 v)
if (!event.hasStock(quantity)) throw OUT_OF_STOCK;

int updated = eventRepository.updateStockIfVersionMatches(id, v, s - quantity);
// UPDATE event SET remaining_stock = :s-q, stock_version = :v + 1 WHERE id = ? AND stock_version = :v
if (updated == 0) throw new StockVersionConflictException(eventId);   // 누가 먼저 썼다 → 롤백
```

```java
// OptimisticRetryOrderFacade (트랜잭션 바깥)
for (int attempt = 1; attempt <= maxAttempts; attempt++) {   // 기본 50회
    try {
        return orderService.create(userId, eventId);           // 새 트랜잭션
    } catch (StockVersionConflictException e) {
        sleep(backoff);                                        // 기본 10ms
    }
}
throw new BusinessException(ORDER_RETRY_EXHAUSTED);           // 503
```

| 결정 | 이유 |
|---|---|
| JPA `@Version` 대신 `stockVersion` 컬럼 + 직접 UPDATE | `@Version`을 붙이면 **모든** dirty checking UPDATE에 버전 검사가 들어간다. 0·1단계 재현 테스트까지 동작이 바뀐다. |
| 재시도는 트랜잭션 **바깥**(Facade) | 같은 트랜잭션에서 다시 읽으면 REPEATABLE READ 스냅샷 때문에 **충돌 전 옛 값**이 보인다. 계속 충돌한다. |
| 시도 횟수 상한 + 짧은 대기 | 무한 재시도는 부하가 몰릴 때 위험하다. 상한을 넘기면 `ORDER_RETRY_EXHAUSTED`(503)로 실패한다. |
| 충돌 신호는 `BusinessException`이 아닌 별도 예외 | 사용자에게 보일 에러가 아니라 "다시 시도하라"는 내부 신호다. |

- 프로퍼티: `kift.order.optimistic-max-attempts`(기본 `50`), `kift.order.optimistic-retry-backoff`(기본 `10ms`)

<br>

### ③ 조건부 UPDATE

```java
int updated = eventRepository.decreaseStockIfAvailable(eventId, quantity);
// UPDATE event SET remaining_stock = remaining_stock - :q WHERE event_id = ? AND remaining_stock >= :q

EventEntity event = eventRepository.findByEventId(eventId);   // 가격·PK가 필요하다. 없으면 EVENT_NOT_FOUND
if (updated == 0) throw OUT_OF_STOCK;
```

- 확인(`>= q`)과 차감(`- q`)을 **한 문장**에서 DB가 처리한다.
- 💡 ②와 비교: ②는 **애플리케이션이 계산한 값**(`s - q`)을 쓰고, ③은 **DB가 계산**(`remaining_stock - q`)한다.
- 차감한 **뒤에** 이벤트를 조회한다. 자기 트랜잭션이 바꾼 값은 보이므로 최신 재고가 나온다.

<br>

### 설정: 필요한 프로퍼티와 생기는 빈

| 방식 | 필요한 프로퍼티 | 생기는 빈 | 호출하는 빈 | HTTP 진입점 (`kift.order.entry`) |
|---|---|---|---|---|
| ① 비관적 락 | `kift.order.stock-strategy=pessimistic` | `PessimisticLockStockReserver` | `OrderService` | 없음 (기본값 `service`) |
| ② 낙관적 락 | `kift.order.stock-strategy=optimistic` | `OptimisticLockStockReserver` | `OptimisticRetryOrderFacade` | `optimistic-retry` |
| ③ 조건부 UPDATE | `kift.order.stock-strategy=conditional-update` | `ConditionalUpdateStockReserver` | `OrderService` | 없음 (기본값 `service`) |

- 조정용: `kift.order.optimistic-max-attempts`(기본 `50`), `kift.order.optimistic-retry-backoff`(기본 `10ms`) (②)
- `OptimisticRetryOrderFacade`는 조건 없이 **항상** 빈으로 생긴다. ②는 반드시 이 Facade로 호출해야 충돌 시 재시도한다.
- `stock-strategy`는 값 하나만 고를 수 있다. 값마다 `StockReserver` 구현체가 하나만 빈으로 등록된다.

<br>

## 3. 결과

[공통 테스트 조건](README.md#3-테스트-방법)으로 실행한 결과다. 재고 5개 이벤트에 100명이 동시에 요청했다.

| 방식 | 주문 | 성공 응답 | 남은 재고 | 실제 차감 | 재시도 | |
|---|---:|---:|---:|---:|---:|:---:|
| ① 비관적 락 | **5** | 5 | 0 | 5 | – | ✅ |
| ② 낙관적 락 + 재시도 | **5** | 5 | 0 | 5 | 21 | ✅ |
| ③ 조건부 UPDATE | **5** | 5 | 0 | 5 | – | ✅ |

<br>

```
[Pessimistic]        요청=100, 성공=5, 실패=95 {OUT_OF_STOCK=95}, 소요=899ms  | 주문 수=5, 남은 재고=0, 실제 차감=5
[Optimistic]         요청=100, 성공=5, 실패=95 {OUT_OF_STOCK=95}, 소요=814ms  | 주문 수=5, 남은 재고=0, 실제 차감=5, 재시도=21
[ConditionalUpdate]  요청=100, 성공=5, 실패=95 {OUT_OF_STOCK=95}, 소요=1867ms | 주문 수=5, 남은 재고=0, 실제 차감=5
```

- 2단계 테스트만 두 번, 전체 테스트로 한 번, 모두 세 번 실행했다. 세 방식 모두 세 번 다 주문 5건이었다.
- ②의 재시도 횟수는 21 → 21 → 45로 실행마다 달랐다.
- `ORDER_RETRY_EXHAUSTED`는 한 번도 나오지 않았다. 50회 상한까지 간 요청이 없었다.
- 소요 시간은 실행 순서(JVM 워밍업)에 따라 흔들려서 방식 간 비교에 쓰지 않는다. 처리량 비교는 마지막 부하 테스트 단계에서 한다.

<br>

> 📌 0·1단계 재현 테스트도 같이 돌렸다. `stockVersion` 컬럼을 추가한 뒤에도 0단계는 주문 50건, 1단계 ①은 39건으로 여전히 초과 판매가 재현됐다.

<br>

## 4. 동작 원리

### 공통: 왜 DB 락은 서버 2대에서도 되나?

락과 버전이 **DB에** 있다. 서버가 몇 대든 같은 DB의 같은 row를 보므로, 1단계 "서버 2대" 문제가 생기지 않는다.

<br>

### ① 비관적 락: 잠그고 읽는다

| 순서 | 요청 A | 요청 B | DB 재고 |
|:---:|---|---|:---:|
| 1 | `FOR UPDATE` → row **X락**, 재고 **3** | | 3 |
| 2 | 2로 차감, 주문 저장 | `FOR UPDATE` → **락 대기** | 3 |
| 3 | 커밋 → 재고 **2**, 락 해제 | | 2 |
| 4 | | 락 획득, 재고 **2** 읽음 | 2 |

- 락은 **커밋할 때** 풀린다. 1단계에서 직접 맞춰야 했던 "락 범위 ⊇ 트랜잭션"을 DB가 보장한다.
- 💡 `FOR UPDATE`는 스냅샷이 아니라 **최신 커밋 값**을 읽는다(current read). 그래서 REPEATABLE READ에서도 옛 값을 읽지 않는다.

<br>

### ② 낙관적 락: 읽고, 쓸 때 확인한다

| 순서 | 요청 A | 요청 B | DB (재고, 버전) |
|:---:|---|---|:---:|
| 1 | 읽기 → (3, v7) | 읽기 → (3, v7) | (3, v7) |
| 2 | `UPDATE ... WHERE version = 7` → **1건** | | (2, v8) |
| 3 | 커밋 | `UPDATE ... WHERE version = 7` → **0건** | (2, v8) |
| 4 | | 충돌 → 롤백 → **새 트랜잭션으로 재시도** | |
| 5 | | 읽기 → (2, v8) → `UPDATE ... WHERE version = 8` → 1건 | (1, v9) |

- 0단계의 갱신 유실을 **감지해서 버리고** 다시 한다.
- 재시도가 21~45번으로 생각보다 적었던 이유:
  - 커넥션 풀이 10개라서 동시에 DB에 들어가는 요청이 많아야 10개다.
  - 재고가 0이 되면 읽는 단계에서 `OUT_OF_STOCK`으로 끝난다. 충돌은 재고가 남아 있는 동안만 생긴다.
- ⚠️ 재고가 많아지면 성공할 때마다 같이 읽은 요청들이 전부 충돌하는 일이 더 오래 이어진다. 재고 5개 조건에서만 측정했으므로, 재고가 클 때의 재시도 수는 부하 테스트 단계에서 확인한다.

<br>

### ③ 조건부 UPDATE: 한 문장으로 끝낸다

- `UPDATE`도 **최신 커밋 값**을 읽고(current read), 그 row에 X락을 건 채 `WHERE remaining_stock >= q`를 확인한다.
- 애플리케이션이 "읽기 → 판단 → 쓰기"를 나누지 않으므로 그 사이에 끼어들 틈이 없다.
- 계산도 DB가 하므로(`remaining_stock - q`) 덮어쓰기도 없다.
- ⚠️ X락은 ①처럼 **커밋까지** 유지된다(주문 저장 포함). 같은 이벤트의 요청은 여전히 하나씩 처리된다. 다만 쿼리가 하나 줄고, 재시도도 없다.

<br>

### 세 방식 비교

| 항목 | ① 비관적 락 | ② 낙관적 락 | ③ 조건부 UPDATE |
|---|---|---|---|
| 충돌을 다루는 방식 | 미리 막는다 (대기) | 나중에 감지한다 (재시도) | DB가 한 문장으로 처리 |
| 재고 차감 쿼리 | SELECT FOR UPDATE + UPDATE | SELECT + UPDATE (+ 재시도마다 반복) | UPDATE + SELECT |
| 락 대기 중 커넥션 | 잡고 기다린다 | 기다리지 않는다 (재시도 사이 반납) | 잡고 기다린다 |
| 추가 코드 | 거의 없음 | 버전 컬럼, 재시도 Facade, 충돌 예외 | 쿼리 1개 |
| 잘 맞는 상황 | 충돌이 잦을 때 | 충돌이 드물 때 | 단순 증감 (재고, 좋아요 수 등) |
| 선착순 재고 | ✅ | ⚠️ 충돌이 몰려 재시도가 늘어난다 | ✅ 가장 단순하다 |

<br>

## 5. 한계와 다음 단계

### 현재 방식의 한계

- ⚠️ **hot row**: 같은 이벤트의 요청이 모두 **재고 row 하나**에서 경쟁한다. ①③은 이 row에서 줄을 서고, ②는 재시도가 늘어난다.
- ⚠️ **부하가 전부 DB로**: 락 대기와 재시도가 모두 DB 커넥션과 쿼리를 쓴다. ①③은 락을 기다리는 동안 커넥션을 붙잡고 있어서 커넥션 풀(10개)이 먼저 바닥날 수 있다.
- ⚠️ **감사 필드**: ②③의 벌크 UPDATE는 `updatedAt`, `updatedBy`를 갱신하지 않는다.
- ⚠️ **낙관적 락의 전제**: 재고를 바꾸는 **모든 경로**가 `stockVersion`을 올려야 성립한다. 지금은 프로퍼티로 방식을 하나만 고르므로 문제가 없다.

<br>

### 다음 단계에서 할 일

- [ ] (3단계) 락을 **Redis**로 옮겨서 DB 커넥션을 락 대기에 쓰지 않는다 (Lettuce 스핀 락 → Redisson).
- [ ] (4단계) 재고 자체를 Redis에서 원자적으로 줄인다 (DECR → Lua).

<br>

## 6. 관련 코드

공통 코드는 [README](README.md#4-공통-코드)에 있다.

| 파일 | 역할 |
|---|---|
| `order/stock/PessimisticLockStockReserver` | ① 비관적 락 |
| `order/stock/OptimisticLockStockReserver` | ② 버전 검사 UPDATE |
| `order/stock/StockVersionConflictException` | ② 충돌 신호 (재시도용) |
| `order/facade/OptimisticRetryOrderFacade` | ② 트랜잭션 밖 재시도 |
| `order/stock/ConditionalUpdateStockReserver` | ③ 조건부 UPDATE |
| `event/entity/EventEntity` | `stockVersion` 컬럼 추가 (`@Version` 아님) |
| `event/repository/EventRepository` | `updateStockIfVersionMatches`, `decreaseStockIfAvailable` 추가 |
| `order/exception/OrderErrorCode` | `ORDER_RETRY_EXHAUSTED` 추가 |
| `test/.../order/concurrency/stage2/PessimisticLockOrderConcurrencyTest` | ① 테스트 |
| `test/.../order/concurrency/stage2/OptimisticLockOrderConcurrencyTest` | ② 테스트 |
| `test/.../order/concurrency/stage2/ConditionalUpdateOrderConcurrencyTest` | ③ 테스트 |
