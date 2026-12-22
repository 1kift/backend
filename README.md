# Kift

<br>

## 1. 소개

> **Kift**(Kilo + Gift)는 정해진 시각에 열리는 이벤트에서 기프티콘을 **1,000원에 한정 수량**으로 판매하는 서비스입니다.
> 
> 이벤트가 열리는 순간 주문이 한꺼번에 몰리고, 기다리는 사람들은 실시간 채팅으로 이야기합니다.
> 
> 이 Repo는 주문·결제를 맡는 API 서버와 채팅 서버를 담고 있습니다. 화면은 [kift-frontend](https://github.com/1kift/frontend)에 있습니다.

<br>

### 기술 스택

| 구분 | 기술 |
|---|---|
| 언어, 프레임워크 | Java 25, Spring Boot 4.1.3, Gradle 멀티 모듈 |
| 데이터 | Spring Data JPA, MySQL, Redis (Lettuce, Redisson, Lua, Pub/Sub, Streams) |
| 인증 | Spring Security, JWT |
| 실시간 | WebSocket, STOMP |
| AI | Spring AI 2.0.3, Claude Haiku 5.5 |
| 결제 | PortOne V2 |
| 테스트 | JUnit, Testcontainers, REST Assured |

<br>

## 2. 아키텍처

```mermaid
flowchart LR
    Client["클라이언트"]

    subgraph Backend["백엔드"]
        API["server-api :8080<br/>회원, 상품, 이벤트, 주문, 결제"]
        Chat["server-chat :8081<br/>실시간 채팅, 제재, AI 판별"]
    end

    MySQL[("MySQL")]
    Redis[("Redis")]
    PortOne["PortOne"]
    Claude["Claude Haiku 5.5<br/>(SSAFY GMS 경유)"]

    Client -->|REST| API
    Client -->|"STOMP, REST"| Chat
    API --> MySQL
    API -.->|"재고 락, 재고 차감 (선택)"| Redis
    API <-->|"결제 조회, 환불, 웹훅"| PortOne
    Chat --> MySQL
    Chat -->|"채팅 기록, Pub/Sub, Stream"| Redis
    Chat -.->|"묶음 판별 (선택)"| Claude
```

| 모듈 | 역할 |
|---|---|
| `server-api` | 회원·상품·이벤트·주문·결제 API. JWT를 발급합니다 |
| `server-chat` | WebSocket 채팅, 도배 차단, 경고·정지, AI 판별 |
| `domain` | 두 서버가 함께 쓰는 JPA 엔티티와 리포지토리 |
| `common-jwt` | JWT 발급과 검증 |
| `common-web` | 공통 응답 형식과 예외 처리 |

<br>

## 3. ERD

```mermaid
erDiagram
    user ||--o{ orders : "주문"
    user ||--o{ payment : "결제"
    user ||--o{ chat : "작성"
    product ||--o{ event : "판매"
    event ||--o{ orders : "선점"
    orders ||--o{ payment : "결제 시도"
    chat ||--o{ chat_sanction : "증거"

    user {
        bigint id PK
        varchar email UK
        varchar nickname UK
        char phone UK
        varchar role "USER, ADMIN"
        boolean deleted
    }
    product {
        bigint id PK
        varchar code UK
        varchar name
        int price
        int stock
        boolean deleted
    }
    event {
        bigint id PK
        char event_id UK
        bigint product_id FK
        int price
        int total_stock
        int remaining_stock
        datetime open_at
        datetime close_at
        varchar status "OPEN, CLOSED"
        bigint stock_version "낙관적 락"
    }
    orders {
        bigint id PK
        varchar order_no UK
        bigint user_id FK
        bigint event_id FK
        int quantity
        int total_price
        varchar status "PENDING, PAID, EXPIRED"
        datetime expired_at
    }
    payment {
        bigint id PK
        varchar payment_id UK
        varchar transaction_id
        bigint order_id FK
        bigint user_id FK
        varchar payment_status "READY, PAID, FAILED, CANCELLED"
        int amount
    }
    chat {
        bigint id PK
        char chat_id UK
        bigint user_id FK
        varchar content
        datetime sent_at
    }
    chat_sanction {
        bigint id PK
        bigint evidence_id FK "chat.id"
        varchar sanction_type "WARNING, BAN"
        varchar reason
        datetime expires_at
        datetime revoked_at
    }
```

`chat` 테이블에는 모든 채팅이 아니라 **제재 증거로 남긴 채팅만** 저장합니다. 일반 채팅은 Redis에 최근 200개까지 둡니다.

<br>

## 4. 트러블 슈팅

| 주제                                 | 문제 | 해결 | 결과 |
|------------------------------------|---|---|---|
| [선착순 재고 동시성](docs/order/README.md) | 재고 5개에 100명이 동시에 주문하면 주문이 **50건** 생겼습니다 | 락 없음 → JVM 락 → DB 락 → Redis 락 → Redis 원자 연산을 같은 테스트로 비교 | DB 락부터는 세 단계 모두 정확히 **5건** |
| [채팅 판별기 선정](docs/chat/ai-experiment-plan.md) | 금칙어 필터가 ‘시발점’은 막고 ‘ㅅㅂ’은 놓쳤습니다 | 금칙어, 로컬 모델 5종, 외부 AI API를 비교해 Claude Haiku 5.5 선택 | 문제 채팅 60건 중 **19건 → 60건** 탐지, 정상 채팅 40건 중 **4건 → 0~1건** 오탐 |
| [채팅 전송과 AI 판별 분리](docs/chat/04-connect.md) | AI 응답을 기다리면 채팅 전송도 늦어집니다 | 채팅을 먼저 방송하고 Redis Stream에서 워커 4개가 최대 50건씩 묶어 판별 | 초당 100건씩 5,000건을 보낸 실험 3회 평균, 기록·방송 **p95 1.1ms**, 가림까지 **p50 11.3초** |
| [채팅 중복 제재 방지](https://github.com/1kift/backend/blob/43cea53004334468f219d7bb6161f5cf89fc5354/server-chat/src/test/java/io/github/kift/server/chat/ChatModerationIntegrationTest.java#L421-L438) | 같은 욕설 메시지를 다시 처리하면 경고가 두 번 쌓일 수 있습니다 | 회원 행을 잠근 뒤 `chatId`로 기존 제재 증거 확인 | 스레드 6개로 욕설 3건을 각각 두 번씩 처리해도 **경고 3건, 정지 1건** |
| [결제 중복 확정 방지](https://github.com/1kift/backend/blob/43cea53004334468f219d7bb6161f5cf89fc5354/server-api/src/main/java/io/github/kift/server/api/payment/application/PaymentService.java#L187-L205) | 결제 한 건에 브라우저의 완료 요청과 PortOne 웹훅이 동시에 도착할 수 있습니다 | `paymentId`로 결제 행을 잠근 뒤 처리 상태 확인 | 로컬 실험에서 **동시 호출 8회, 모의 PortOne 조회 1회** |
| [주문 만료와 결제 승인](https://github.com/1kift/backend/blob/43cea53004334468f219d7bb6161f5cf89fc5354/server-api/src/test/java/io/github/kift/server/api/payment/service/PaymentApiTest.java#L195-L234) | 재고를 돌려놓은 뒤 도착한 승인으로 주문이 결제 완료될 수 있습니다 | 만료 처리와 결제 확인이 같은 주문 행을 잠그고 주문 상태와 실제 승인 시각 확인 | 이미 만료된 주문은 **`EXPIRED` 유지**, 뒤늦게 확인한 결제는 자동 환불 |
| [미완료 결제 조회 누락](https://github.com/1kift/backend/blob/43cea53004334468f219d7bb6161f5cf89fc5354/server-api/src/test/java/io/github/kift/server/api/payment/scheduler/UnfinishedPaymentSchedulerTest.java#L115-L126) | 매번 첫 100건의 조회가 실패하면 뒤의 결제는 확인할 수 없습니다 | 마지막 결제번호 다음부터 100건씩 이어서 조회하고 건별로 처리 | 앞의 100건이 모두 실패해도 **101번째 결제의 환불 요청** 확인 |

채팅 경고와 결제 확정에는 **멱등성**이라는 공통점이 있습니다. 같은 메시지나 결제 결과를 여러 번 받아도 한 번 처리했을 때와 같은 결과가 남아야 합니다.

<details>
<summary><b>욕설 한 건이 왜 경고 두 건으로 쌓일 수 있나요?</b></summary>

이미 경고가 한 번 있는 회원이 욕설을 한 번 더 보냈다고 가정합니다. 워커가 두 번째 경고를 DB에 저장한 직후, Redis에 처리 완료 신호(`XACK`)를 보내기 전에 멈출 수 있습니다. 다른 워커가 같은 메시지를 다시 받아 경고를 추가하면 회원은 욕설 두 건으로 세 번째 경고를 받아 정지됩니다.

그래서 [경고를 기록할 때](https://github.com/1kift/backend/blob/43cea53004334468f219d7bb6161f5cf89fc5354/server-chat/src/main/java/io/github/kift/server/chat/moderation/ChatSanctionService.java#L73-L86) 먼저 회원 행을 잠급니다. 같은 회원의 경고 수를 한 번에 한 워커만 갱신할 수 있습니다. 이어서 같은 `chatId`의 증거가 이미 있으면 추가 경고 없이 끝냅니다. 이 회원의 경고는 **두 번**으로 유지됩니다.

</details>

<details>
<summary><b>결제는 한 번인데 서버에 왜 요청이 두 번 오나요?</b></summary>

결제창이 끝나면 브라우저가 `POST /api/v1/payments/complete`로 결과를 묻습니다. PortOne도 `POST /api/v1/payments/webhook`으로 승인을 알립니다. 브라우저를 바로 닫아도 서버가 결제를 확인할 수 있도록 두 경로를 모두 사용합니다.

1. 먼저 [결제 행을 잠근 요청](https://github.com/1kift/backend/blob/43cea53004334468f219d7bb6161f5cf89fc5354/domain/src/main/java/io/github/kift/domain/payment/repository/PaymentRepository.java#L20-L21)이 PortOne에서 승인 내역을 조회합니다. 같은 결제번호로 들어온 다른 요청은 기다립니다.
2. 금액과 승인 시각 등 검증을 통과하면 결제와 주문을 `PAID`로 바꾸고 트랜잭션을 커밋합니다.
3. 기다리던 요청은 잠금을 얻은 뒤 `PAID`를 확인하고 추가 조회 없이 끝납니다.

[웹훅 재전송 테스트](https://github.com/1kift/backend/blob/43cea53004334468f219d7bb6161f5cf89fc5354/server-api/src/test/java/io/github/kift/server/api/payment/service/PaymentApiTest.java#L236-L249)에서는 같은 웹훅을 두 번 보냈습니다. 별도 로컬 실험에서는 하나의 결제번호로 완료 처리 4회와 웹훅 처리 4회를 동시에 호출했습니다. 두 경우 모두 모의 PortOne을 한 번만 조회했고 결제와 주문은 `PAID`가 됐습니다.

</details>

<br>

## 5. 실행 방법 & API

> JDK 25와 Docker가 필요합니다. 명령은 Bash 기준이고, 루트에서 실행합니다.

<br>

### MySQL과 Redis

```bash
docker run -d --name kift-mysql -p 127.0.0.1:3306:3306 -e MYSQL_ROOT_PASSWORD=root -e MYSQL_DATABASE=kift mysql:8.0
docker compose -f server-chat/compose.yaml up -d
```

<br>

### server-api

```bash
./gradlew :server-api:bootRun --args='--kift.order.stock-strategy=conditional-update'
```

- 재고 방식의 기본값은 문제를 재현하는 `no-lock`입니다. 초과 주문을 막으려면 위처럼 방식을 지정하세요. 다른 방식은 [설정 표](docs/order/README.md#5-방식-선택-프로퍼티)에 있습니다.
- 개발용 계정이 함께 만들어집니다: `user1@gmail.com`(회원), `admin1@gmail.com`(관리자), 비밀번호는 모두 `asdf1234`입니다.
<details>
<summary><b>server-api (8080)</b></summary>

<br>

| 메서드 | 경로 | 설명 | 권한 |
|---|---|---|---|
| POST | `/api/v1/auth/signup` | 회원가입 | 모두 |
| POST | `/api/v1/auth/login` | 로그인, 토큰 발급 | 모두 |
| GET | `/api/v1/auth/check/email` | 이메일 중복 확인 | 모두 |
| GET | `/api/v1/auth/check/nickname` | 닉네임 중복 확인 | 모두 |
| GET | `/api/v1/auth/check/phone` | 전화번호 중복 확인 | 모두 |
| GET | `/api/v1/users` | 회원 목록 | 관리자 |
| GET, PUT, DELETE | `/api/v1/users/me` | 내 정보 조회, 수정, 탈퇴 | 회원 |
| POST | `/api/v1/users/me/password/verify` | 비밀번호 확인 | 회원 |
| GET, POST | `/api/v1/products` | 상품 목록, 등록 | 관리자 |
| GET, PUT, DELETE | `/api/v1/products/{code}` | 상품 조회, 수정, 삭제 | 관리자 |
| POST | `/api/v1/products/{code}/restore` | 삭제한 상품 복구 | 관리자 |
| GET | `/api/v1/events` | 이벤트 목록 | 모두 |
| GET | `/api/v1/events/upcoming` | 다음 이벤트 | 모두 |
| GET | `/api/v1/events/{eventId}/result` | 이벤트 결과 | 회원 |
| POST | `/api/v1/events` | 이벤트 등록 | 관리자 |
| GET, PUT, DELETE | `/api/v1/events/{eventId}` | 이벤트 조회, 수정, 삭제 | 관리자 |
| POST | `/api/v1/orders` | 주문 (재고 선점) | 회원 |
| GET | `/api/v1/orders` | 내 주문 목록 | 회원 |
| GET | `/api/v1/orders/{orderNo}` | 내 주문 상세 | 회원 |
| GET | `/api/v1/orders/{orderNo}/checkout` | 결제 화면 정보 | 회원 |
| POST | `/api/v1/payments` | 결제 준비 | 회원 |
| POST | `/api/v1/payments/complete` | 결제 결과 확인 | 회원 |
| POST | `/api/v1/payments/webhook` | PortOne 웹훅 | 서명 검증 |

결제 결과를 확인할 때는 `paymentId`를 보냅니다. 결제창에서 `FAILURE_TYPE_PG`를 받으면 `code`에 담아 함께 보냅니다.
이때 PortOne 조회 결과가 미결제이면 해당 결제만 `FAILED`로 바꾸고 주문은 유지합니다. 기한 안에 다시 결제를 준비하면 새 `paymentId`를 받습니다.

</details>

<br>

### server-chat

> server-api가 만든 테이블을 쓰므로 **server-api를 먼저 켜 주세요.**

AI 판별을 켜면 일반 회원이 보낸 모든 메시지를 Redis Stream에 넣어 AI가 판별합니다. 단독 욕설과 변형된 표현 모두 같은 과정을 거칩니다. AI가 욕설(`ABUSE`)로 판정하면 메시지를 `****`로 가리고 작성자에게만 경고를 보냅니다. 광고와 개인정보는 가리기만 합니다.

욕설 경고는 날짜에 관계없이 메시지당 한 번씩 누적됩니다. 1·2회는 계속 채팅할 수 있고, 3회부터는 관리자가 정지를 해제할 때까지 전송할 수 없습니다. 정지를 해제하면 욕설 경고가 초기화됩니다. 도배 제한은 별도로 적용됩니다.

원문이 먼저 전달됩니다. 클라이언트는 `/topic/chat/events`를 구독하고 `CHAT_MASKED`를 받으면 해당 `chatId`의 내용을 `****`로 바꿔야 합니다. AI 판별을 끄거나 판별이 끝내 실패하면 해당 메시지에 자동 가림과 경고가 적용되지 않습니다.

```bash
export KIFT_DB_URL=jdbc:mysql://localhost:3306/kift
export KIFT_DB_USERNAME=root
export KIFT_DB_PASSWORD=root
./gradlew :server-chat:bootRun
```
<details>
<summary><b>server-chat (8081)</b></summary>

<br>

**STOMP**

| 구분 | 경로 | 설명 |
|---|---|---|
| 연결 | `/ws/chat` | 토큰 없이 연결하면 읽기만 할 수 있습니다 |
| 전송 | `/app/chat/send` | 채팅 보내기 (회원) |
| 구독 | `/topic/chat` | 새 채팅 |
| 구독 | `/topic/chat/events` | 채팅 숨김·가림 알림 |
| 구독 | `/user/queue/errors` | 내 오류와 욕설 경고(`CHAT_WARNING`)·정지(`CHAT_SANCTIONED`) 알림. 욕설 적발 알림에는 `warningCount` 포함 |

**REST**

| 메서드 | 경로 | 설명 | 권한 |
|---|---|---|---|
| GET | `/api/v1/chats` | 최근 채팅 | 모두 |
| POST | `/api/v1/admin/chats/messages/{chatId}/warnings` | 경고 | 관리자 |
| POST | `/api/v1/admin/chats/messages/{chatId}/bans` | 정지 | 관리자 |
| POST | `/api/v1/admin/chats/messages/{chatId}/hide` | 채팅 숨김 | 관리자 |
| GET | `/api/v1/admin/chats/sanctions` | 제재 목록 | 관리자 |
| GET | `/api/v1/admin/chats/sanctions/{id}/evidence` | 제재 증거 | 관리자 |
| POST | `/api/v1/admin/chats/sanctions/{id}/revoke` | 제재 해제 | 관리자 |

</details>

<br>

### 환경 변수

| 이름 | 서버 | 용도 |
|---|---|---|
| `KIFT_DB_URL`, `KIFT_DB_USERNAME`, `KIFT_DB_PASSWORD` | server-chat | DB 연결 (필수) |
| `JWT_SECRET_KEY` | 둘 다 | JWT 서명 키. 두 서버가 같은 값을 써야 합니다. 로컬용 기본값이 있으며, 배포할 때는 반드시 바꿔 주세요 |
| `PORTONE_API_SECRET` | server-api | 결제 조회와 환불. 없으면 결제 확인만 실패합니다 (`prod` 프로필에서는 서버가 켜지지 않습니다) |
| `PORTONE_WEBHOOK_SECRET` | server-api | 웹훅 서명 검증 |
| `CHAT_MODERATION_ENABLED` | server-chat | AI 판별을 켭니다. GMS 키 없이 실행할 때는 `false`로 설정합니다. 배포 Compose 기본값은 `false`입니다 |
| `GMS_BASE_URL`, `GMS_KEY` | server-chat | AI 판별을 켤 때 필요합니다 |

- AI 판별을 켜면 채팅 본문이 외부 GMS로 전송됩니다. 로컬에서 사용하는 키는 `.env`([예시](.env.example))에 넣을 수 있습니다.
- 5,000건 판별 실험은 `EVAL_REDIS_PORT`에 비어 있는 별도 Redis의 포트를 지정합니다. 6379와 16379는 사용할 수 없습니다. 실험은 기존 데이터를 삭제하지 않습니다.

<br>

### 테스트

```bash
./gradlew :server-api:test     # 동시성 테스트 포함. Docker 필요
./gradlew :server-chat:test     # 통합 테스트는 건너뜁니다
./gradlew :server-chat:eval    # 판별기 실험. 실제 AI를 호출하므로 비용이 듭니다
```

<br>

### 배포

`main`에 머지되면 CI 통과 후 서버 이미지가 GHCR에 올라가고, 서버가 새 이미지로 다시 뜹니다. 서버 준비와 롤백은 [deploy/README.md](deploy/README.md)에 있습니다.

<br>

## 6. 한계와 다음 단계

- **부하 테스트**: 정확성만 확인했고 방식별 처리량은 아직 재지 않았습니다. [계획](docs/order/benchmark-plan.md)대로 측정한 뒤 대기열이나 Kafka가 필요한지 정할 예정입니다.
- **Redis 재고 적재**: 4단계 방식은 이벤트가 열리기 전에 재고를 Redis에 넣어야 하는데, 이 작업은 아직 테스트 코드에서만 합니다.
- **AI 판별 후속 작업**: 의심 채팅을 모아 보고 잘못 가린 채팅을 되돌리는 관리자 기능이 없습니다.
- **채팅 화면**: 프론트엔드에 아직 없습니다.
