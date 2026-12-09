# 1단계: synchronized → ReentrantLock

> **한 줄 요약**
> 
> 락을 **트랜잭션 안에** 걸면 여전히 주문이 46건 생긴다. **트랜잭션 바깥에서** 감싸야 정확히 5건이 된다. 하지만 서버가 2대면 다시 10건이 된다.

<br>

| 구분 | 내용 |
|---|---|
| 🎯 목표 | JVM 락(`synchronized`, `ReentrantLock`)으로 재고 선점을 한 번에 한 요청만 처리한다. |
| ❌ 문제 | 트랜잭션 안의 락은 커밋 전에 풀린다. JVM 락은 서버가 여러 대면 소용없다. |
| 🔍 원인 | 락 범위와 트랜잭션 범위가 다르다. 락이 JVM 메모리 안에만 있다. |
| ➡️ 다음 | 2단계: 모든 서버가 공유하는 **DB 락**을 쓴다. |

<br>

## 1. 이전 단계의 문제

[0단계](00-no-lock.md)에서 재고 5개에 **주문 50건**이 생겼다.
여러 요청이 재고를 **동시에 읽고 → 판단하고 → 쓰기** 때문이다.

➡️ 가장 단순한 해결책: **이 구간을 한 번에 한 요청만** 실행하게 만든다.

<br>

## 2. 구현

세 가지 방식을 순서대로 시도했다.

| # | 방식 | 락 위치 | 클래스 |
|:---:|---|---|---|
| ① | `synchronized` | 트랜잭션 **안** (재고 선점 메서드) | `SynchronizedStockReserver` |
| ② | `synchronized` | 트랜잭션 **바깥** (Facade) | `SynchronizedOrderFacade` |
| ③ | 이벤트별 `ReentrantLock` + `tryLock` | 트랜잭션 **바깥** (Facade) | `ReentrantLockOrderFacade` |

<br>

### ① 트랜잭션 안의 synchronized

```java
@Override
public synchronized EventEntity reserve(String eventId, int quantity) {
    // 0단계와 같은 코드: 읽기 → 판단 → 쓰기
}
```

- `OrderService.create`(`@Transactional`) 안에서 호출된다.

<br>

### ② Facade에서 synchronized

```java
public synchronized OrderCreateResponse create(Long userId, String eventId) {
    return orderService.create(userId, eventId);   // 트랜잭션 시작 ~ 커밋
}
```

- 💡 Facade에는 `@Transactional`을 **붙이지 않는다.** 붙이면 커밋이 다시 락 해제 뒤로 밀린다.

<br>

### ③ 이벤트별 ReentrantLock

```java
ReentrantLock lock = locks.computeIfAbsent(eventId, k -> new ReentrantLock());

if (!lock.tryLock(waitTimeout.toMillis(), MILLISECONDS)) {   // 기본 5초
    throw new BusinessException(ORDER_LOCK_TIMEOUT);
}
try {
    return orderService.create(userId, eventId);   // 커밋까지 끝난 뒤
} finally {
    lock.unlock();                                  // 락 해제
}
```

| 결정 | 이유 |
|---|---|
| 이벤트마다 락을 따로 | ②는 **모든 이벤트**가 락 하나를 기다린다. 서로 다른 이벤트끼리는 기다릴 필요가 없다. |
| `tryLock` + 타임아웃 | `synchronized`는 무한정 기다린다. 오래 기다리면 실패 응답(`ORDER_LOCK_TIMEOUT`, 503)을 준다. |
| 대기 시간은 프로퍼티 | `kift.order.lock-wait-timeout` (기본 `5s`) |

<br>

### 설정: 필요한 프로퍼티와 생기는 빈

| 방식 | 필요한 프로퍼티 | 생기는 빈 | 호출하는 빈 | HTTP 진입점 (`kift.order.entry`) |
|---|---|---|---|---|
| ① 트랜잭션 안 synchronized | `kift.order.stock-strategy=synchronized` | `SynchronizedStockReserver` | `OrderService` | 없음 (기본값 `service`) |
| ② Facade synchronized | 없음 (`stock-strategy` 기본값 `no-lock`) | `NoLockStockReserver` | `SynchronizedOrderFacade` | `synchronized` |
| ③ 이벤트별 ReentrantLock | 없음 (`stock-strategy` 기본값 `no-lock`) | `NoLockStockReserver` | `ReentrantLockOrderFacade` | `reentrant-lock` |

- 조정용: `kift.order.lock-wait-timeout`(기본 `5s`, ③)
- `SynchronizedOrderFacade`, `ReentrantLockOrderFacade`는 조건 없이 **항상** 빈으로 생긴다.
- Facade는 `OrderService`를 감싸는 별도 빈이라 선택 대상이 아니다. 테스트가 직접 주입해서 쓴다.

<br>

## 3. 결과

[공통 테스트 조건](README.md#3-테스트-방법)으로 실행한 결과다. 재고 5개 이벤트에 100명이 동시에 요청했다.

| 방식 | 주문 | 성공 응답 | 남은 재고 | 실제 차감 | 소요 | |
|---|---:|---:|---:|---:|---:|:---:|
| ① 트랜잭션 안 synchronized | **46** | 46 | 0 | 5 | 1686ms | ❌ |
| ② Facade synchronized | **5** | 5 | 0 | 5 | 1719ms | ✅ |
| ③ Facade ReentrantLock | **5** | 5 | 0 | 5 | 2728ms | ✅ |
| ③ ReentrantLock, **서버 2대** | **10** | 10 | 0 | 5 | 1171ms | ❌ |

<br>

```
[SyncInTx]          요청=100, 성공=46, 실패=54 {OUT_OF_STOCK=54}, 소요=1686ms | 주문 수=46, 남은 재고=0, 실제 차감=5
[SyncFacade]        요청=100, 성공=5,  실패=95 {OUT_OF_STOCK=95}, 소요=1719ms | 주문 수=5,  남은 재고=0, 실제 차감=5
[ReentrantLock]     요청=100, 성공=5,  실패=95 {OUT_OF_STOCK=95}, 소요=2728ms | 주문 수=5,  남은 재고=0, 실제 차감=5
[ReentrantLock x2]  요청=100, 성공=10, 실패=90 {OUT_OF_STOCK=90}, 소요=1171ms | 주문 수=10, 남은 재고=0, 실제 차감=5
```

- 두 번 실행했다. ①은 42건 → 46건으로 달라졌고, 나머지는 두 번 모두 같은 주문 수가 나왔다.
- 소요 시간은 테스트 실행 순서(JVM 워밍업)에 따라 흔들려서 방식 간 비교에는 쓰지 않는다. 처리량 비교는 마지막 부하 테스트 단계에서 한다.
- `ORDER_LOCK_TIMEOUT`은 한 번도 나오지 않았다. 요청 100건이 5초 대기 안에 모두 처리됐다.

<br>

<details>
<summary>"서버 2대"는 어떻게 테스트했나</summary>

- `ReentrantLockOrderFacade`를 `new`로 **두 개** 만들었다. 락 맵이 인스턴스마다 따로라서 JVM 두 개와 같다.
- 두 Facade는 같은 `OrderService`와 같은 MySQL을 쓴다 (DB는 공유하는 실제 구성과 같다).
- 요청을 짝수/홀수 번호로 나눠 번갈아 보냈다 (로드 밸런서 라운드 로빈).

</details>

<br>

## 4. 원인 분석

### ① 왜 트랜잭션 안의 synchronized는 실패하나?

```
트랜잭션 시작 → [락 획득 → 읽기·판단·차감 → 락 해제] → 주문 저장 → 커밋
                                             ↑ 틈 ↑
```

- `@Transactional`은 **프록시**가 메서드 바깥에서 트랜잭션을 시작하고 커밋한다.

<br>

재고 차감은 **커밋할 때** DB에 반영된다. 락은 그보다 먼저 풀린다.

| 순서 | 요청 A | 요청 B | DB 재고 |
|:---:|---|---|:---:|
| 1 | 락 획득, 재고 조회 → **3**, 2로 계산 | 락 대기 | 3 |
| 2 | **락 해제** (아직 커밋 전) | | 3 |
| 3 | 주문 저장 중 | 락 획득, 재고 조회 → **3** | 3 |
| 4 | 커밋 → 재고 **2** | 2로 계산 | 2 |
| 5 | | 커밋 → 재고 **2** | **2** |

➡️ 락은 지켰지만 B는 **A가 커밋하기 전의 값**을 읽었다. 0단계와 같은 갱신 유실이다.

<br>

> 📌 **핵심**: 락은 **커밋이 끝날 때까지** 잡고 있어야 한다. 그래서 락이 트랜잭션 **바깥**을 감싸야 한다.

<br>

### ② ③ 왜 Facade는 성공하나?

```
[락 획득 → 트랜잭션 시작 → 읽기·판단·차감 → 주문 저장 → 커밋 → 락 해제]
```

- 다음 요청은 항상 **앞 요청이 커밋한 값**을 읽는다. 읽기 → 판단 → 쓰기가 사실상 원자적이 된다.

<br>

### synchronized vs ReentrantLock

| 항목 | `synchronized` | `ReentrantLock` |
|---|---|---|
| 락 단위 | 객체 하나 (Facade 전체) | 원하는 키 (여기서는 이벤트별) |
| 대기 시간 제한 | ❌ 무한 대기 | ✅ `tryLock(timeout)` |
| 인터럽트 응답 | ❌ | ✅ |
| 해제 | 블록이 끝나면 자동 | `finally`에서 직접 `unlock()` |

<br>

### 서버 2대에서 왜 다시 깨지나?

JVM 락은 **그 JVM 안에서만** 보인다.
서버 1의 락과 서버 2의 락은 서로를 모르므로, 각 서버에서 한 요청씩 **동시에 2개**가 재고를 읽는다.
두 요청이 같은 값을 읽고 덮어쓰면서 0단계와 같은 문제가 생겼다 (주문 10건, 차감 5).

<br>

## 5. 한계와 다음 단계

### 현재 방식의 한계

- ❌ **다중 서버**: 서버가 2대만 돼도 초과 판매가 다시 생긴다. 실제 운영에서는 쓸 수 없다.
- ❌ **처리량**: 같은 이벤트의 요청은 DB 왕복을 포함해 **하나씩** 처리된다. 요청을 기다리는 스레드가 톰캣 스레드를 붙잡고 있다.
- ⚠️ **락 맵 누수**: 이벤트별 락이 맵에 계속 쌓인다. 안전하게 지우려면 참조 카운트 같은 장치가 필요하다.
- ⚠️ **실수하기 쉬움**: Facade에 `@Transactional`을 붙이거나 다른 곳에서 `OrderService`를 바로 호출하면 락이 무력화된다.

<br>

### 2단계에서 할 일: DB 락

- [ ] 모든 서버가 공유하는 **DB에서** 동시성을 제어한다.
- [ ] 비관적 락(`SELECT ... FOR UPDATE`)으로 재고 행을 잠근다.
- [ ] 낙관적 락(`@Version`)에서 충돌이 몰릴 때 재시도가 얼마나 늘어나는지 본다.
- [ ] 조건부 UPDATE(`remaining_stock >= :qty`) 한 문장으로 읽기·판단·쓰기를 합친다.

<br>

## 6. 관련 코드

공통 코드는 [README](README.md#4-공통-코드)에 있다.

| 파일 | 역할 |
|---|---|
| `order/stock/SynchronizedStockReserver` | ① 트랜잭션 안 synchronized (실패 재현용) |
| `order/facade/SynchronizedOrderFacade` | ② Facade synchronized |
| `order/facade/ReentrantLockOrderFacade` | ③ 이벤트별 ReentrantLock + tryLock |
| `order/exception/OrderErrorCode` | `ORDER_LOCK_TIMEOUT` 추가 |
| `test/.../order/concurrency/stage1/SynchronizedInTxOrderConcurrencyTest` | ① 재현 테스트 |
| `test/.../order/concurrency/stage1/SynchronizedFacadeOrderConcurrencyTest` | ② 테스트 |
| `test/.../order/concurrency/stage1/ReentrantLockOrderConcurrencyTest` | ③ 테스트 + 서버 2대 재현 |
