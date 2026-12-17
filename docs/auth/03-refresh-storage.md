# 3단계 · MySQL에서 Refresh Token 관리하기

> **한 줄 요약**
>
> 로그인할 때 Refresh Token의 해시를 저장한다. 서버가 그 행을 삭제하면 JWT의 서명과 만료 시각이 유효해도 다시 쓸 수 없다.

| 구분 | 내용 |
|---|---|
| 목표 | 회원 한 명이 가진 두 토큰 중 하나만 무효화한다. |
| 변경 | 기존 로그인과 재발급 API에 MySQL 저장과 대조를 추가한다. |
| 유지 | 로그인 응답, 재발급 요청과 응답, 두 토큰의 유효기간은 그대로다. |
| 다음 | 사용자가 직접 로그아웃할 수 있게 한다. |

<br>

## 1. 같은 회원의 토큰 A와 B

14시와 14시 1분에 같은 회원이 두 번 로그인했다고 하자. 두 Refresh Token은 각각 A와 B다. 14시 5분에 서버에서 A만 무효화한 뒤, 14시 11분에 두 토큰으로 재발급을 요청한다.

| 단계 | 토큰 A | 토큰 B |
|---|---|---|
| [2단계](02-reissue.md) | 개별 회수 수단이 없어 재발급 가능 | 재발급 가능 |
| 3단계 | A의 저장 기록을 삭제해 재발급 거부 | B의 기록은 남아 있어 재발급 가능 |

```mermaid
sequenceDiagram
    participant C as 클라이언트
    participant S as API 서버
    participant DB as MySQL
    C->>S: 첫 번째 로그인
    S->>DB: A의 해시, 회원 ID, 만료 시각 저장
    S-->>C: Access와 Refresh A
    C->>S: 두 번째 로그인
    S->>DB: B의 해시, 회원 ID, 만료 시각 저장
    S-->>C: Access와 Refresh B
    Note over S,DB: 테스트에서 서버 내부의 무효화 메서드 호출
    S->>DB: A의 해시와 일치하는 행만 삭제
    C->>S: A로 재발급 요청
    S->>DB: 활성 회원과 A의 저장 기록 확인
    DB-->>S: A 없음
    S-->>C: 401 INVALID_REFRESH_TOKEN
    C->>S: B로 재발급 요청
    S->>DB: 활성 회원과 B의 저장 기록 확인
    DB-->>S: B 유효
    S-->>C: 200 OK · 새 Access Token
```

<br>

## 2. 왜 MySQL부터 쓸까?

재발급할 때 이미 MySQL에서 활성 회원을 조회한다. 우선 같은 DB에서 저장과 무효화를 검증한다. 일반 보호 API를 호출할 때는 Refresh Token 테이블을 조회하지 않는다.

| 기준 | MySQL | Redis |
|---|---|---|
| 만료 | 조회 시 만료 시각을 비교하고, 지난 행을 주기적으로 삭제한다. | 키에 남은 유효시간을 [TTL로 설정](https://redis.io/docs/latest/commands/expire/)할 수 있다. |
| 재시작 | 데이터가 유지되는 스키마라면 저장한 행을 다시 조회할 수 있다. | [영속성 설정](https://redis.io/docs/latest/operate/oss_and_stack/management/persistence/)에 따라 복구 범위가 달라진다. |
| 운영 | 기존 회원 DB를 사용한다. | 이 경로에서 Redis 연결과 장애 처리도 필요하다. |

성능은 이번 단계에서 측정하지 않았다.

<br>

## 3. 로그인과 재발급 사이에 저장하는 값

로그인 한 번마다 `refresh_token` 테이블에 한 행을 추가한다. 사용자에게는 기존처럼 원본 JWT를 반환한다.

| 열 | 저장하는 값 | 쓰임새 |
|---|---|---|
| `user_id` | 로그인한 회원의 ID | 현재 활성 회원과 발급 대상이 같은지 확인한다. |
| `token_hash` | Refresh Token 전체의 SHA-256 해시, 16진수 64자 | 고유 인덱스로 토큰 한 건을 찾는다. 원문은 저장하지 않는다. |
| `expires_at` | JWT에 서명된 만료 시각(`exp`) | 정리 작업을 기다리지 않고 만료된 행을 거부한다. |

로그인 트랜잭션이 커밋된 뒤 응답한다. 저장에 실패하면 토큰을 내보내지 않는다.

재발급할 때는 먼저 JWT 검증과 활성 회원 조회를 수행한다. 이어서 **요청 토큰의 해시와 현재 회원 ID가 모두 일치하고 만료 시각이 미래인 행**이 있는지 확인한다.

- 기록이 없거나 만료됐으면 `401 INVALID_REFRESH_TOKEN`을 반환한다.
- 저장소 장애로 확인할 수 없으면 `500 INTERNAL_ERROR`를 반환한다. JWT 검증만으로 발급하지 않는다.
- 유효한 행이 있으면 새 Access Token을 발급한다. 기존 Refresh Token의 만료 시각은 그대로다.

<br>

## 4. 검증 결과

MySQL 8.0 테스트 컨테이너에서 로그인과 재발급은 MockMvc로 호출했다. 무효화는 서버 내부의 `RefreshTokenStore.revoke(A)`를 직접 호출했다.

| 시나리오 | 확인한 동작 |
|---|---|
| 로그인 한 번 | 저장된 해시가 MySQL `SHA2` 결과와 일치하고, 회원 ID와 JWT 만료 시각도 일치 |
| 같은 회원이 두 번 로그인 | 두 행이 저장되고 회수 전 A로 재발급 성공 |
| A를 두 번 회수 | 첫 호출만 행을 삭제하고 B 한 행이 남음 |
| 회수 후 A와 B로 각각 재발급 | A는 `401 INVALID_REFRESH_TOKEN`, B는 `200 OK` |
| DB의 만료 시각만 과거로 변경 | 정리 전에도 재발급 거부. 정리 후 유효한 행만 남음 |
| 저장된 회원 ID를 다른 회원으로 변경 | 같은 토큰 해시로 요청해도 재발급 거부 |

2026-12-16에 [기본 인증 테스트](README.md#기본-인증-테스트) 54건과 MySQL 통합 테스트 4건을 포함해 관련 테스트 **109건이 통과했다.** 채팅 서버가 공유하는 스키마는 별도 MySQL 8.4 컨테이너에서 기존 테스트 스키마에 새 SQL을 적용한 뒤 JPA 검증까지 확인했다.

Docker가 실행 중인 환경에서 아래 명령으로 [MySQL 통합 테스트](../../server-api/src/test/java/io/github/kift/server/api/auth/RefreshTokenStorageTest.java)를 재현할 수 있다.

```sh
sh ./gradlew :server-api:test --tests 'io.github.kift.server.api.auth.RefreshTokenStorageTest'
```

<br>

## 5. 적용할 때 달라지는 점

- **이전 토큰** · 2단계에서 발급한 Refresh Token은 DB에 기록이 없다. 다음 재발급 시 다시 로그인해야 한다. 이미 발급한 Access Token의 검증 방식은 유지한다.
- **테이블 생성** · [서버 기본 설정](../../server-api/src/main/resources/application.yaml)은 `ddl-auto: create`라 서버를 다시 시작하면 기존 테이블을 다시 만든다. 이 설정에서는 로그인 기록도 사라진다. 데이터를 유지하는 기존 스키마에는 [테이블 생성 SQL](../../database/v5-auth-refresh.sql)을 한 번 적용해야 한다. 채팅 서버도 같은 스키마를 검증한다.
- **만료 정리** · 서버 기동 한 시간 후 첫 정리를 실행하고, 이전 작업이 끝난 뒤 한 시간 간격으로 만료된 행을 지운다. 테스트에서는 정리 메서드를 직접 실행했다.

<br>

## 6. 한계와 다음 단계

이제 서버 내부에서 특정 Refresh Token을 회수할 수 있다. 사용자가 직접 요청할 로그아웃 API는 4단계에서 추가한다. 회수한 토큰으로는 새 Access Token을 받을 수 없지만 이미 발급한 Access Token은 만료 전까지 사용할 수 있다.

| 파일 | 먼저 볼 부분 |
|---|---|
| [AuthTokenService.java](../../server-api/src/main/java/io/github/kift/server/api/auth/service/AuthTokenService.java) | 로그인 시 저장, 재발급 전 회원과 저장 기록 확인 |
| [RefreshTokenStore.java](../../server-api/src/main/java/io/github/kift/server/api/auth/service/RefreshTokenStore.java) | 해시 계산, 토큰별 회수, 만료 정리 |
| [RefreshTokenEntity.java](../../domain/src/main/java/io/github/kift/domain/auth/entity/RefreshTokenEntity.java) | 저장하는 열과 인덱스 |
| [RefreshTokenRepository.java](../../domain/src/main/java/io/github/kift/domain/auth/repository/RefreshTokenRepository.java) | 유효한 행 조회와 삭제 조건 |

[이전 단계](02-reissue.md) · [단계별 결과](README.md) · [4단계로 이동](04-logout.md)
