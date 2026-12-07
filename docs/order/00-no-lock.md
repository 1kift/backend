# 0단계: 동시성 처리 없는 재고 선점 — 문제 재현

<br>

## 1. 배경과 목표

### 서비스 상황
- 상품을 1000원에 파는 선착순 이벤트를 연다. 예: 18:00:00 오픈, 재고 5개.
- 오픈 순간 "구매하기" 요청이 한꺼번에 몰린다.
- 구매 요청이 성공하면 **재고를 1개 선점**하고 결제 대기(`PENDING`) 주문을 만든다.
  - 결제는 PortOne으로 이어서 진행한다.
  - 만료 시간(`expiredAt`)까지 결제하지 않으면 주문이 만료된다.

### 핵심 요구사항
**재고 수보다 많은 주문이 생기면 안 된다.**

선착순의 기준은 "버튼을 누른 시각"이 아니라 **재고 차감에 먼저 성공한 순서**다.
요청이 서버에 도착하는 순서는 네트워크 지연이나 스레드 스케줄링에 따라 매번 달라지기 때문이다.

### 0단계의 목표
본격적인 동시성 제어에 앞서 아래를 준비한다.
1. **재고 선점 방식을 갈아 끼울 수 있는 구조**를 만든다.
2. 모든 단계에 똑같이 쓸 **동시성 테스트**를 만든다.
3. 동시성 처리가 없으면 실제로 문제가 생기는지 **직접 재현**한다.

<br>

## 2. 구현

### 구조
```
OrderController (POST /api/v1/orders)
  └─ OrderService.create(userId, eventId)        @Transactional
       ├─ StockReserver.reserve(eventId, 1)      ← 재고 선점 전략 (단계마다 교체)
       ├─ event.isOpen(now) 검사                  ← 판매 기간 밖이면 예외 → 차감도 롤백
       └─ OrderEntity.pending(...) 저장           ← PENDING, expiredAt = now + 1분
```

- **`StockReserver` 인터페이스 (전략 패턴)**
  - 재고 선점 로직만 분리했다.
  - 이후 단계(synchronized, DB 락, Redis 등)는 구현체만 추가하면 되고, 주문 생성 흐름과 테스트는 그대로 재사용한다.
- **재고 차감과 주문 저장을 하나의 트랜잭션으로 묶었다.**
  - 판매 기간 검사에 실패하는 등 중간에 예외가 나면 재고 차감도 함께 롤백된다.
- **사용자 검증은 다시 하지 않는다.**
  - 요청마다 `JWTVerificationFilter`가 DB에서 회원 존재와 탈퇴 여부를 이미 확인한다.
  - 트래픽이 가장 몰리는 구매 경로에 중복 조회를 넣지 않았다.

### 0단계 구현체: `NoLockStockReserver`
```java
EventEntity event = eventRepository.findByEventId(eventId)   // ① 읽기
        .orElseThrow(...);
if (!event.hasStock(quantity)) {                              // ② 판단
    throw new BusinessException(OUT_OF_STOCK);
}
event.decreaseStock(quantity);                                // ③ 쓰기 (커밋 시 dirty checking으로 UPDATE)
```

평범한 JPA 코드지만, **①읽기 → ②판단 → ③쓰기** 사이에 다른 트랜잭션이 끼어들 틈이 있다.
`EventEntity.decreaseStock()`이 재고가 음수가 되는 것은 막는다. 하지만 이 검사는 **자기가 읽은 값** 기준이라 동시성은 막지 못한다.

### 동시성 테스트 환경
- **실제 MySQL 8.0 (Testcontainers)**
  - H2는 락과 격리 수준 동작이 MySQL과 달라서 쓰지 않았다.
  - 개발 DB에도 영향을 주지 않는다.
  - 프로젝트의 `JpaConfig`가 `spring.datasource.jdbc-url`을 직접 바인딩하는 커스텀 DataSource라서 `@ServiceConnection`이 적용되지 않는다. 그래서 `@DynamicPropertySource`로 접속 정보를 덮어썼다.
- **`ConcurrencyRunner`**
  - 스레드 32개가 `CountDownLatch`(ready/start)에서 대기하다가 **동시에 출발**한다. 오픈 정각 상황을 흉내 낸 것이다.
  - 성공 수, 실패 수(에러 코드별), 소요 시간을 집계한다.
- 테스트 메서드에 `@Transactional`을 붙이지 않았다.
  - 붙이면 테스트 데이터가 커밋되지 않아 다른 스레드에서 보이지 않는다.
  - 요청마다 자기 트랜잭션에서 실행된다는 전제도 깨진다.

<br>

## 3. 결과

재고 5개 이벤트에 사용자 100명이 동시에 구매 요청을 보낸 결과다.

| 항목 | 기대값 | 실제값 |
|---|---|---|
| 성공 응답 | 5 | **50** |
| 생성된 주문 | 5 | **50** |
| 실패 (`OUT_OF_STOCK`) | 95 | 50 |
| 남은 재고 | 0 | 0 |
| 실제 차감량 (총재고 − 남은 재고) | 5 | 5 |
| 소요 시간 | — | 약 3초 |

```
[NoLock] 요청=100, 성공=50, 실패=50 {OUT_OF_STOCK=50}, 소요=2951ms
         | 주문 수=50, 남은 재고=0, 실제 차감=5
```

수치는 실행마다 달라질 수 있다. 이번 두 번의 실행에서는 둘 다 주문 50건이 나왔다.

<br>

## 4. 원인 분석

### 문제 1: 초과 판매 (oversell)
재고가 5개인데 **주문이 50건** 생겼다. 결제까지 이어지면 재고보다 10배 많은 상품을 팔게 된다.

### 문제 2: 갱신 유실 (lost update)
주문은 50건인데 **재고는 5만 줄었다.** 남은 재고가 0이라 겉보기에는 정상처럼 보여서 더 위험하다.
모니터링에서 재고 수치만 봐서는 문제를 발견하기 어렵다.

재고가 3일 때 두 트랜잭션이 동시에 들어온 경우를 보면 원인이 보인다.

| 시점 | 트랜잭션 A | 트랜잭션 B | DB의 재고 |
|---|---|---|---|
| t1 | 재고 조회 → 3 | | 3 |
| t2 | | 재고 조회 → 3 | 3 |
| t3 | 3 ≥ 1 통과, 메모리에서 2로 변경 | 3 ≥ 1 통과, 메모리에서 2로 변경 | 3 |
| t4 | `UPDATE ... SET remaining_stock = 2` 커밋 | | 2 |
| t5 | 주문 저장 | `UPDATE ... SET remaining_stock = 2` 커밋 | **2** |
| t6 | | 주문 저장 | 2 |

- 주문은 2건 생겼는데 재고는 1만 줄었다.
- JPA dirty checking은 `stock = stock - 1`이 아니라 **"내가 읽은 값에서 계산한 결과값"**을 그대로 덮어쓴다. 그래서 먼저 커밋한 A의 차감을 B가 지워 버린다.
- MySQL InnoDB의 기본 격리 수준(REPEATABLE READ)에서 일반 SELECT는 락 없는 스냅샷 읽기다. 그래서 A와 B는 서로를 기다리지 않고 같은 값을 읽는다.

### 정리
문제의 본질은 **"재고를 읽고 판단하고 쓰는 과정"이 원자적이지 않다**는 것이다.
여러 요청이 같은 재고 값을 보고 모두 "재고 있음"으로 판단한다.

<br>

## 5. 현재 방식의 한계와 다음 단계

| 한계 | 설명 |
|---|---|
| 초과 판매 | 재고보다 많은 주문이 생성된다. |
| 갱신 유실 | 차감이 서로 덮어써져 재고 수치와 주문 수가 맞지 않는다. |
| 불일치를 발견하기 어려움 | 남은 재고는 0으로 정상처럼 보여서 재고 값만으로는 이상을 알 수 없다. |

**다음 단계(1단계)에서 할 일**
- 가장 단순한 해결책인 `synchronized`로 재고 선점 구간을 한 번에 한 스레드만 실행하게 만든다.
- `@Transactional`과 함께 쓸 때 **커밋 전에 락이 풀려서** 여전히 문제가 생기는지 확인한다.
- 서버가 여러 대일 때는 JVM 락이 의미가 없다는 점도 함께 확인한다.

<br>

## 6. 관련 코드
- `server-api/.../order/stock/StockReserver.java`: 재고 선점 전략 인터페이스
- `server-api/.../order/stock/NoLockStockReserver.java`: 0단계 구현
- `server-api/.../order/service/OrderService.java`: 주문 생성 (재고 선점 + PENDING 주문 저장)
- `domain/.../event/entity/EventEntity.java`: `isOpen`, `hasStock`, `decreaseStock`
- `server-api/src/test/.../order/concurrency/`
  - `MySqlContainerTestSupport`
  - `ConcurrencyRunner`
  - `NoLockOrderConcurrencyTest`
