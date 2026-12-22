# 재고 선점 동시성 제어 — 진행 계획 (작업 지침)

> "plan.md 보고 N단계 진행해"라는 요청을 받으면 이 문서부터 읽고 진행한다.
> 각 단계를 끝내면 이 문서의 **진행 현황**과 **단계별 메모**를 갱신한다.

## 진행 현황
| 단계 | 방식 | 상태 | 문서 |
|---|---|---|---|
| 0 | 동시성 처리 없음 (문제 재현) | ✅ 완료 | 00-no-lock.md |
| 1 | synchronized → ReentrantLock | ✅ 완료 | 01-synchronized.md |
| 2 | DB 락: 비관적 락 → 낙관적 락 → 조건부 UPDATE | ✅ 완료 | 02-db-lock.md |
| 3 | Redis 분산 락: Lettuce 스핀 락 → Redisson | ✅ 완료 | 03-redis-lock.md |
| 4 | Redis 원자 연산: DECR → Lua 스크립트 | ✅ 완료 | 04-redis-atomic.md |
| 5 | 대기열 / Kafka 비동기 처리 등 (부하 테스트 결과로 결정) | ⏸ 도입하지 않음 | [99-benchmark.md](99-benchmark.md) 8절 |
| 부하 테스트 | k6로 2~4단계 9개 방식을 500명/1000명 동시 요청에서 비교 (5단계보다 먼저) | ✅ 완료 | [99-benchmark.md](99-benchmark.md) ([계획](benchmark-plan.md)) |

## 각 단계 공통 작업 순서
1. `StockReserver`의 새 구현체를 `server-api/.../order/stock/`에 추가한다.
   - 락이 트랜잭션 바깥을 감싸야 하는 방식(synchronized, Redis 락)은 `OrderService.create`를 감싸는 **Facade**를 만든다. 락 획득 → 트랜잭션(재고 차감 + 주문 저장) 커밋 → 락 해제 순서가 되게 한다.
2. 동시성 테스트를 추가한다: `server-api/src/test/.../order/concurrency/stageN/<방식>OrderConcurrencyTest` (N = 단계 번호)
   - `concurrency/support`의 `MySqlContainerTestSupport`(Redis가 필요하면 `RedisContainerTestSupport`)를 상속하고 `ConcurrencyRunner.run(100, ...)`를 쓴다.
   - 기본값(`no-lock`)이어도 `@TestPropertySource(properties = "kift.order.stock-strategy=...")`로 재고 차감 방식을 항상 명시한다. Facade 테스트도 마찬가지다.
   - 정상 단언: `orderCount == 5`, `remainingStock == 0`, `success == 5`, `orderCount == 총재고 − 남은 재고`
   - "실패하는 현상"을 보여 주는 게 목적인 경우(예: synchronized + @Transactional)는 0단계처럼 **문제를 단언하는 재현 테스트**로 만든다.
   - 로그 형식: `log.info("[방식] {} | 주문 수={}, 남은 재고={}, 실제 차감={}", result, ...)`
3. 실행: Docker가 켜져 있어야 한다.
   - `./gradlew :server-api:test --tests "*XxxOrderConcurrencyTest*"`
   - 마지막에 `./gradlew :server-api:test` 전체를 돌린다.
4. **실제 실행 결과 수치로** `docs/order/NN-*.md`를 작성하고 `docs/order/README.md` 표를 갱신한다. 포트폴리오용이다.
5. 이 문서의 진행 현황과 단계별 메모를 갱신한다.
6. 커밋은 사용자가 요청할 때만 한다.

## 단계 문서(NN-*.md) 작성 규칙
- 한국어로 쓰고, `00-no-lock.md`의 형식을 따른다. **가독성이 최우선이다.** 사용자가 처음 버전을 "가독성이 너무 안 좋다"고 해서 다시 썼다.
  - 맨 위에 `> 한 줄 요약` 인용 블록과 요약 표(목표/문제/원인/다음)를 둔다.
  - 섹션 사이와 `###` 하위 섹션 사이는 `<br>`로 띄운다 (사용자가 직접 넣은 스타일).
  - **모든 단계에 공통인 내용은 README에만 둔다.** 상황·요구사항, 주문 생성 구조와 설계 포인트, 테스트 방법·조건, 공통 코드가 여기에 해당한다. 단계 문서에는 그 단계에서 달라지는 내용만 쓰고, 공통 내용은 README 앵커로 링크한다. 공통 내용이 바뀌면 README를 고친다.
  - 문장은 짧게 쓰고, 한 문단은 1~2문장으로 쓴다. 설명이 길어지면 표(결정 | 이유)나 번호 목록으로 바꾼다.
  - 강조할 내용은 `> 💡`, `> ⚠️`, `> 📌` 콜아웃으로 쓴다. 결과 표에는 ✅/❌를 붙인다.
  - 부수적인 설명(테스트 환경을 구성한 이유 등)은 `<details>`로 접는다.
  - 다음 단계에서 할 일은 체크리스트(`- [ ]`)로 쓴다. 관련 코드는 표(파일 | 역할)로 쓴다.
- 섹션 순서: 한 줄 요약 + 요약 표 → 1. 이전 단계의 문제 (0단계만 "이번 단계의 목표") → 2. 구현 → 3. 결과 → 4. 원인 분석/동작 원리 → 5. 한계와 다음 단계 → 6. 관련 코드 (그 단계 파일만)
- 단계를 끝내면 README 단계 표의 "문서"와 "결과" 칸을 채운다.
- 수치는 반드시 실제 테스트 출력에서 가져온다. 추정한 값은 쓰지 않는다.

## 현재 구조 (4단계 기준)
- `OrderController`: `POST /api/v1/orders`. `OrderService` 대신 `OrderCreator`를 주입받는다.
  - `order/config/OrderEntryConfig`가 `kift.order.entry`(기본 `service`)로 구현을 골라 `@Primary` 위임 빈으로 노출한다. 값: `service`, `synchronized`, `reentrant-lock`, `optimistic-retry`, `lettuce`, `redisson`(redis-lock.enabled 필요), `redis-decr`, `redis-lua`(redis-stock.enabled 필요). 알 수 없는 값이나 빈이 없으면 기동 실패. `stock-strategy`와의 조합은 검증하지 않는다.
  - `@AuthenticationPrincipal CustomUserDetails`로 사용자를 받는다.
  - `ApiResponse.ok(orderCreator.create(...), "주문이 생성되었습니다.")`로 응답한다.
- `OrderService.create(Long userId, String eventId)`: `@Transactional`, 반환은 `OrderCreateResponse`
  1. `stockReserver.reserve(eventId, ORDER_QUANTITY)`
  2. `event.isOpen(now)`가 아니면 `EVENT_NOT_OPEN` (예외로 차감도 롤백)
  3. `OrderEntity.pending(userId, event.getId(), qty, price*qty, now + ORDER_EXPIRE_MINUTES)` 저장. orderNo(UUID)는 엔티티가 만든다.
- `StockReserver.reserve(String eventId, int quantity)`
  - 반환: 재고를 차감한 `EventEntity`
  - 예외: 이벤트가 없으면 `EVENT_NOT_FOUND`, 재고가 부족하면 `OUT_OF_STOCK` (`BusinessException`)
  - 계약: 호출자의 트랜잭션 안에서 실행된다.
  - 구현체 선택: 프로퍼티 `kift.order.stock-strategy`로 정한다 (1단계에서 결정). 각 구현체에 `@ConditionalOnProperty(name = "kift.order.stock-strategy", havingValue = "...")`를 붙이고, `NoLockStockReserver`만 `matchIfMissing = true`(기본값 `no-lock`). 테스트는 `@TestPropertySource(properties = "kift.order.stock-strategy=...")`로 고른다.
- Facade (`order/facade/`): 락이 트랜잭션 바깥을 감싸야 하는 방식에 쓴다. `OrderService`를 감싸는 별도 빈이고 `@Transactional`을 붙이지 않는다. `OrderService`와 함께 모두 `OrderCreator`를 구현한다. 테스트는 직접 주입하고, HTTP는 `kift.order.entry`로 고른다.
  - `SynchronizedOrderFacade`, `ReentrantLockOrderFacade` (이벤트별 락 맵, `tryLock`, 대기 시간 `kift.order.lock-wait-timeout` 기본 5s, 실패하면 `ORDER_LOCK_TIMEOUT`)
  - `OptimisticRetryOrderFacade` (2단계): `StockVersionConflictException`이면 새 트랜잭션으로 재시도. `kift.order.optimistic-max-attempts` 기본 50, `kift.order.optimistic-retry-backoff` 기본 10ms, 다 쓰면 `ORDER_RETRY_EXHAUSTED`. 관찰용 재시도 카운터(`retryCount()`, `resetRetryCount()`)가 있다.
  - `LettuceSpinLockOrderFacade`, `RedissonLockOrderFacade` (3단계): 락 키 `order:lock:{eventId}`, 대기 시간은 `kift.order.lock-wait-timeout` 재사용, 실패하면 `ORDER_LOCK_TIMEOUT`.
    - Lettuce: `SET NX PX` 스핀, 토큰(UUID) + Lua로 해제. `kift.order.lock-lease-time` 기본 5s, `kift.order.lock-spin-interval` 기본 20ms. 관찰용 시도 카운터(`attemptCount()`, `resetAttemptCount()`).
    - Redisson: `tryLock(wait)` (leaseTime 없음 → watchdog), `isHeldByCurrentThread()` 확인 후 unlock.
    - 둘 다 **`kift.order.redis-lock.enabled=true`일 때만** 빈이 생긴다(`RedissonConfig`도 같음). Redisson이 빈 생성 시 바로 연결하기 때문이다. 기본은 false.
  - `RedisStockOrderFacade`(추상) → `RedisDecrOrderFacade`, `RedisLuaOrderFacade` (4단계): Redis 재고 차감 → `orderService.create` → 예외면 `INCRBY`로 보상 후 다시 던짐. 관찰용 카운터 `restoreCount()`(+ DECR은 `negativeCount()`), `resetCounters()`. DB 차감은 `conditional-update`와 함께 쓴다 (사용자 결정).
    - DECR: `exists` 아니면 `STOCK_NOT_LOADED`, `DECRBY` 결과 < 0이면 `INCRBY`로 되돌리고 `OUT_OF_STOCK`.
    - Lua: 키 없음 `-2` → `STOCK_NOT_LOADED`, 부족 `-1` → `OUT_OF_STOCK`.
- `order/redis/RedisStockService` (4단계): 키 `event:stock:{eventId}`. `load(eventId)`로 DB `remainingStock`을 Redis에 적재(덮어쓰기). **오픈 전에 미리 적재**하는 방식이다 (사용자 결정. 첫 요청 때 자동 적재는 하지 않음). 운영에서 언제 `load`할지는 미정. 키가 없으면 주문 실패(`STOCK_NOT_LOADED`).
- Redis 재고 빈(`RedisStockService`, 두 Facade)은 **`kift.order.redis-stock.enabled=true`일 때만** 생긴다. 기본 false.
- `OrderService.ORDER_QUANTITY`는 4단계 Facade가 쓰도록 public이다.
- Redis: `spring-boot-starter-data-redis` + `org.redisson:redisson:4.8.0`(starter 아닌 core, `order/config/RedissonConfig`에서 빈 생성). 주소는 `spring.data.redis.host/port`(application.yaml에 localhost:16379, server-chat과 같은 Redis. 호스트 포트 16379는 Windows 예약 포트 충돌 때문).
- `stock-strategy` 값: `no-lock`(기본), `synchronized`, `pessimistic`, `optimistic`, `conditional-update`
  - 컨트롤러 기본값(`kift.order.entry=service`)은 `OrderService`를 그대로 호출한다. 다른 값은 부하 테스트([benchmark-plan.md](benchmark-plan.md))에 쓰고, 운영(prod)은 `optimistic-retry`를 쓴다.
- `EventEntity`
  - `isOpen(now)`, `hasStock(qty)`, `decreaseStock(qty)` (부족하면 `IllegalStateException`)
  - 재고 필드는 `totalStock`과 `remainingStock`이다.
  - `stockVersion`(2단계): 낙관적 락 전용 일반 컬럼. **JPA `@Version`이 아니다.** `@Version`을 쓰면 dirty checking에 버전 검사가 들어가 0·1단계 재현이 깨지므로 쓰지 않기로 했다 (사용자 결정).
  - 외부 식별자는 `eventId`(UUID 문자열)이고, PK는 `id`(Long)다.
- `OrderErrorCode`: `EVENT_NOT_FOUND`(404), `EVENT_NOT_OPEN`(409), `ALREADY_ORDERED`(409, 기존 주문 정보를 `data`로 내려 줌, `one-order-per-user.md`), `OUT_OF_STOCK`(409), `ORDER_LOCK_TIMEOUT`(503, 1단계 추가), `ORDER_RETRY_EXHAUSTED`(503, 2단계 추가), `STOCK_NOT_LOADED`(503, 4단계 추가)
- `EventRepository`
  - `findForUpdateByEventId`: `PESSIMISTIC_WRITE`. 이벤트 수정/삭제와 2단계 비관적 락이 같이 쓴다.
  - `updateStockIfVersionMatches(id, version, newStock)`, `decreaseStockIfAvailable(eventId, qty)`: 2단계. `@Modifying(clearAutomatically = true)` 벌크 UPDATE라 감사 필드가 갱신되지 않는다.
  - `restoreStock(id, qty)`: 주문 만료용. `remainingStock + q`, `stockVersion + 1`을 한 UPDATE로 (`flushAutomatically`도 켬).
- 주문 만료 ([expiration-plan.md](expiration-plan.md)): `OrderStatus`는 `PENDING`, `PAID`, `EXPIRED`. `OrderEntity.markPaid()`/`expire()`는 `PENDING`이 아니면 `IllegalStateException`.
  - `order/expire/OrderExpirationScheduler`: `expiredAt < now - 30초`인(기한 안에 승인된 결제가 확인될 시간을 준다) `PENDING` 주문을 100건씩 조회 → 주문마다 `OrderExpirationService.expire()`(주문 row `PESSIMISTIC_WRITE` + 상태 확인, `EXPIRED` + DB 재고 복구, 주문 하나 = 트랜잭션 하나) → 커밋 뒤 `RedisStockService` 빈이 있으면 `incrementIfLoaded`(키가 있을 때만 INCRBY).
  - 프로퍼티: `kift.order.expiration.enabled`(기본 `true`, `application-test.yaml`에서 `false`), `kift.order.expire-check-interval`(기본 `30s`).
  - Payment 가드: `PaymentService.sync()`가 주문을 `findForUpdateById`로 잠그고 `PENDING`이 아니면 환불만 한다. 주문 상태는 성공(`PAID`)일 때만 Payment가 바꾸고, `EXPIRED` 전환은 스케줄러만 한다.

## 테스트 인프라
- 공통 헬퍼는 `order/concurrency/support/`에, 단계별 테스트는 `order/concurrency/stageN/`에 둔다.
- `MySqlContainerTestSupport`
  - `@SpringBootTest` + static `org.testcontainers.mysql.MySQLContainer("mysql:8.0")`
  - `JpaConfig`가 `spring.datasource.jdbc-url`을 직접 바인딩하는 커스텀 Hikari DataSource라서 `@ServiceConnection`이 적용되지 않는다. `@DynamicPropertySource`로 jdbc-url, username, password를 덮어쓴다.
- `RedisContainerTestSupport extends MySqlContainerTestSupport` (3단계): static `GenericContainer("redis:7.4")`, `@DynamicPropertySource`로 `spring.data.redis.host/port`와 `kift.order.redis-lock.enabled=true`, `kift.order.redis-stock.enabled=true`를 넣는다. `redisAddress()`로 테스트용 RedissonClient를 따로 만들 수 있다.
- `ConcurrencyRunner.run(requestCount, IntConsumer)`
  - 스레드 풀 32개, ready/start 래치로 동시에 출발시킨다. 60초 타임아웃이다.
  - `Result(requests, success, failures(에러코드별), elapsedMs)`를 반환한다.
- 의존성(`server-api/build.gradle`): `spring-boot-testcontainers`, `testcontainers-junit-jupiter`, `testcontainers-mysql`
- 테스트 메서드에는 `@Transactional`을 붙이지 않는다. 정리는 `@AfterEach`의 `deleteAllInBatch()`로 한다.
- 감사 필드(`createdBy` 등)는 인증 정보가 없으면 `SecurityAuditorAware`가 0L을 넣는다. 테스트에서 별도 처리가 필요 없다.

## 프로젝트 컨벤션 (지킬 것)
- 요청 DTO의 검증 메시지는 `XxxFieldRules` 상수로 관리한다 (`OrderFieldRules`, `EventFieldRules` 등).
- 응답 DTO는 `static from(Entity)` 팩토리로 만든다. **서비스가 응답 DTO를 반환**하고, 컨트롤러는 `ApiResponse.ok(..., "메시지")`로 감싸기만 한다.
- 응답에 내부 PK(id, userId, eventId Long)는 노출하지 않는다.
- 에러는 도메인별 `XxxErrorCode implements ErrorCode` + `BusinessException`으로 처리한다.
- 서비스에서 사용자 존재 확인을 다시 하지 않는다. `JWTVerificationFilter`가 요청마다 `findByEmailAndDeletedFalse`로 이미 확인한다.
- 사용자와는 한국어로 대화한다.

## 단계별 메모
### 0단계 (완료)
- 결과: 재고 5개, 요청 100건 → 성공 50, 주문 50, 남은 재고 0, 실제 차감 5. 두 번 실행해서 두 번 다 같았다.
- 문제: 초과 판매 + 갱신 유실. 원인은 읽기→판단→쓰기가 원자적이지 않은 것, dirty checking이 계산한 값을 그대로 덮어쓰는 것, REPEATABLE READ의 스냅샷 읽기다.
- 참고: 전체 테스트를 한 번 돌렸을 때 결과 XML에 실패 테스트가 없는데도 Gradle이 `:server-api:test FAILED`를 낸 적이 있다. 재실행하니 통과했다. 다시 나오면 `--info` 로그로 원인을 확인한다.

### 1단계 (완료): synchronized → ReentrantLock
- 결과 (2회 실행, 문서에는 두 번째 값을 씀):
  - 트랜잭션 안 synchronized (`SynchronizedStockReserver`): 주문 42 → 46, 차감 5. 재현 성공.
  - Facade synchronized: 주문 5, 남은 재고 0, 성공 5. 2회 동일.
  - Facade ReentrantLock: 주문 5, 남은 재고 0, 성공 5. 2회 동일. `ORDER_LOCK_TIMEOUT`은 나오지 않았다.
  - ReentrantLock 서버 2대: 주문 10, 차감 5. 2회 동일.
- 다중 서버는 포트 2개로 띄우는 대신, 락 맵이 따로인 Facade 인스턴스 2개를 `new`로 만들어 요청을 짝/홀로 나눠 모사했다 (DB는 공유).
- 소요 시간은 테스트 실행 순서(워밍업)에 따라 흔들려서 문서에서 방식 비교에 쓰지 않았다. 처리량 비교는 마지막 단계에서 한다.
- 남은 한계: 락 맵 누수(이벤트별 락을 지우지 않음), 같은 이벤트는 완전 직렬화.

### 2단계 (완료): DB 락
- 결과 (stage2만 2회 + 전체 테스트 1회, 문서에는 두 번째 값을 씀):
  - 비관적 락 (`PessimisticLockStockReserver`): 주문 5, 남은 재고 0, 성공 5. 3회 동일.
  - 낙관적 락 (`OptimisticLockStockReserver` + `OptimisticRetryOrderFacade`): 주문 5, 남은 재고 0, 성공 5. 3회 동일. 재시도 21 → 21 → 45. `ORDER_RETRY_EXHAUSTED`는 나오지 않았다.
  - 조건부 UPDATE (`ConditionalUpdateStockReserver`): 주문 5, 남은 재고 0, 성공 5. 3회 동일.
  - `stockVersion` 추가 후에도 0단계(주문 50)와 1단계 ①(주문 39)의 재현은 그대로였다.
- 낙관적 락 재시도가 "폭주"하지 않은 이유: 커넥션 풀 10개라 동시 진입이 10개 이하이고, 재고가 0이 되면 읽기 단계에서 `OUT_OF_STOCK`으로 끝난다. 재고가 클 때의 재시도 수는 측정하지 않았다 (부하 테스트 단계에서 확인).
- 3단계였던 MySQL 네임드 락은 하지 않기로 했다 (사용자 결정). 뒤 단계 번호를 하나씩 당겼고, 다음은 Redis 분산 락이다.
- 공통 주의: 트랜잭션을 짧게 유지한다 (외부 API 호출 금지). 재고 복구도 원자적 UPDATE로 한다.

### 3단계 (완료): Redis 분산 락
- 결과 (stage3만 2회 + 전체 테스트 1회, 문서에는 두 번째 값을 씀):
  - Lettuce 스핀 락: 주문 5, 남은 재고 0, 성공 5. 3회 동일. SET NX 시도 2693 → 2177 → 1897.
  - Lettuce 서버 2대: 주문 5. 3회 동일. 시도 3071 → 2756 → 2358. 첫 실행 소요 4791ms로 대기 상한 5초에 근접했다.
  - Redisson / Redisson 서버 2대: 주문 5. 3회 동일.
  - `ORDER_LOCK_TIMEOUT`은 나오지 않았다. 테스트 후 락 키가 남지 않는 것도 단언한다.
- 서버 2대 모사: 1단계처럼 Facade 2개를 `new`로 만들었다. Redisson은 서버마다 `RedissonClient`도 따로 만들었다.
- 남은 한계: 같은 이벤트는 여전히 완전 직렬화(재고 없는 요청도 락을 잡고 확인), 단일 Redis 장애, 락(Redis)과 재고(DB)가 다른 저장소.

### 4단계 (완료): Redis 원자 연산
- 결과 (stage4만 2회 + 전체 테스트 1회, 문서에는 두 번째 값을 씀):
  - DECR / Lua 정상 판매: 주문 5, DB 재고 0, Redis 재고 0, 성공 5. 3회 동일. DECR 음수 되돌림 95회(매번), Lua는 0. 보상 0 (DB 트랜잭션 진입 5건뿐).
  - 보상(판매 시작 전 이벤트): 주문 0, DB 재고 5, Redis 재고 5로 복구. 3회 동일. `EVENT_NOT_OPEN` 수는 DECR 5 → 7 → 6, Lua 5 → 5 → 5. 나머지는 `OUT_OF_STOCK`.
  - 관찰: 보상 테스트에서 주문이 0건인데도 93~95건이 `OUT_OF_STOCK`을 받았다 (DB 트랜잭션 동안 Redis 재고가 0 → "일시적 품절").
  - Lua 적재 누락: 10건 모두 `STOCK_NOT_LOADED`, 키를 만들지 않음.
  - 소요: Lua 163 → 202 → 224ms (3단계 락 2~3초). 비교에는 쓰지 않음.
- 남은 한계: 재고 두 곳(적재·보상·대사 필요), 일시적 품절, 보상 전 서버 장애 시 Redis 재고 손실(덜 파는 쪽), Redis 장애, 적재 시점 미정. 대사 작업은 구현하지 않았다.

### 5단계 검토 결정 (2026-12-09): 보류, 부하 테스트 먼저
- 검토한 후보: row 분할 + SKIP LOCKED, Kafka 순수 대기열, Redis 선차감 + Kafka 비동기 저장, 입장 대기열(Redis ZSET).
- 보류한 이유: 재고가 항상 1~10개다. 4단계 Lua가 이미 DB로 가는 요청을 재고 수로 제한한다. 대기열은 트래픽 폭주를 견디기 위한 기술이라, 측정된 병목 없이 넣으면 근거가 약하다 (사용자 결정).
- 부하 테스트를 먼저 하고, 결과를 [benchmark-plan.md](benchmark-plan.md) 7절 판단 기준에 대입해 5단계를 정한다.
- 부하 테스트 계획은 `benchmark-plan.md`에 있다. 진행할 때 이 문서부터 읽는다.

### 부하 테스트 결과와 5단계 결정 (2026-12-20): 도입하지 않음
- 9개 방식 모두 주문 10 = 재고 10 (설정 실험 포함 124회). 503 0건.
- 1000명에서 응답 시간 목표를 만족한 방식: 비관적 락, 낙관적 락 + 재시도, Redis DECR, Redis Lua. 최종 선택은 **낙관적 락 + 재시도**(p95 320ms 이하), 대안은 Redis Lua.
- 5단계를 넣지 않는 이유: 1000명까지 대기열이나 Kafka로 풀 병목이 측정되지 않았다.
- 당시 운영 기본값 `conditional-update`는 1000명에서 경계선이었다 (p95 488~564ms). 2026-12-23에 운영 기본값을 `optimistic` + `optimistic-retry`로 바꿨다.
- 남은 문제: 1000명이 동시에 새로 연결하면 일부 요청이 앱에 닿지 못하고 타임아웃됐다. 재고 방식과 무관하고 근본 원인은 모른다. 자세한 내용은 [99-benchmark.md](99-benchmark.md).

### 이후 단계 공통 고려사항
- 1인 1개 제한: 계정 기준으로 `(user_id, active_event_id)` 유니크 제약을 쓴다. 자세한 내용은 [one-order-per-user.md](one-order-per-user.md).
- 결제 실패나 만료 시 재고를 복구한다. `UPDATE orders SET status='EXPIRED' WHERE id=? AND status='PENDING'`이 1을 반환한 쪽만 복구한다. 4단계 방식을 쓰면 Redis 재고도 같이 복구해야 한다.
- Redis를 쓰는 테스트는 `RedisContainerTestSupport`를 상속하고, 새 Redis 기능도 `kift.order.redis-*.enabled` 같은 조건부 활성화 패턴을 따른다.
