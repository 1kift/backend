# 7단계 · 휴대폰에서 로그아웃하면 PC는 어떻게 될까?

> **한 줄 요약**
>
> 휴대폰에서 로그아웃한 뒤에도 PC의 기존 Access로 내 정보를 조회하고 PC의 Refresh로 새 토큰을 받았다. PC에서 먼저 로그아웃해도 휴대폰의 로그인은 유지됐다.

| 구분 | 내용 |
|---|---|
| 질문 | 서버는 회원이 같은 두 요청을 언제 중복으로 판단할까? |
| 비교 | [6단계](06-concurrency.md)의 같은 Refresh로 보낸 요청과 두 로그인에서 따로 받은 Refresh로 보낸 요청 |
| 확인 방법 | 한 계정으로 로그인 API를 두 번 호출하고 각 응답의 토큰 쌍을 분리해 보관한다. |
| 변경 범위 | 기존 API와 DB 구조를 유지하고 MySQL 통합 테스트를 확장했다. |

이 문서에서 **A0**은 휴대폰이 로그인할 때 받은 Refresh, **B0**은 PC가 받은 Refresh다. 뒤의 숫자는 교체할 때마다 1씩 증가한다. 실제 DB에는 각 값의 SHA-256 해시가 저장된다.

<br>

## 1. 같은 회원인데 왜 둘 다 재발급할 수 있을까?

```mermaid
flowchart TD
    U["같은 회원의 동시 재발급 요청"] --> Q{"제출한 Refresh가 같은가?"}
    Q -->|"예 · 6단계"| S["한 로그인에서 받은 A0<br/>5건 모두 A0 제출"]
    Q -->|"아니요 · 7단계"| D["각자 로그인한 두 기기<br/>휴대폰 A0 · PC B0 제출"]
    S --> X["A0를 삭제한 한 요청만 성공<br/>200 한 건 · 401 네 건"]
    D --> Y["A0와 B0를 각각 삭제<br/>두 요청 모두 200"]
    X --> M["MySQL에 A1 해시 한 건"]
    Y --> N["MySQL에 A1과 B1 해시 두 건"]
    style M fill:#e0f2fe,stroke:#0369a1,color:#0c4a6e
    style N fill:#dcfce7,stroke:#23804a,color:#14532d
```

두 기기가 별도로 로그인해야 오른쪽 흐름이 된다. 휴대폰과 PC가 같은 Refresh를 복사해 쓰면 왼쪽처럼 한 번만 교체할 수 있다.

<br>

## 2. 휴대폰에서 먼저 교체하고 로그아웃하면?

```mermaid
sequenceDiagram
    participant H as 휴대폰
    participant S as API 서버
    participant P as PC
    H->>S: 로그인
    S-->>H: Access와 A0
    P->>S: 같은 회원으로 로그인
    S-->>P: Access와 B0
    Note over H,P: MySQL에 A0와 B0의 해시가 함께 있다
    H->>S: A0로 재발급
    S-->>H: 새 Access와 A1
    P->>S: 기존 Access로 내 정보 조회
    S-->>P: 200 OK
    H->>S: 최신 A1로 로그아웃
    S-->>H: 200 OK
    Note over H,P: MySQL에는 B0의 해시만 남는다
    H->>S: 테스트에서 보관한 A1로 재발급
    S-->>H: 401 INVALID_REFRESH_TOKEN
    P->>S: 기존 Access로 다시 조회
    S-->>P: 200 OK
    P->>S: B0로 재발급
    S-->>P: 새 Access와 B1
```

로그아웃할 때 휴대폰은 **현재 보관 중인 A1**을 제출하고, 기기에서 두 토큰을 모두 지운다. 이미 교체한 A0로 로그아웃하면 성공 응답이 오더라도 A1이 남는다.

<br>

## 3. 로그인별로 구분하는 방법

| 저장 방식 | 같은 회원이 두 번 로그인하면 | 한쪽만 로그아웃하려면 |
|---|---|---|
| 회원당 Refresh 한 건 | 나중에 로그인한 PC의 값이 휴대폰의 값을 덮어쓴다. | 휴대폰의 재발급 권한은 PC 로그인 때 이미 사라진다. |
| 로그인마다 Refresh 한 건 | 같은 `user_id`에 서로 다른 `token_hash` 두 건이 남는다. | 제출한 해시 한 건만 삭제한다. |

현재 구현은 두 번째 방식이다. 로그인마다 JWT 발급 ID(`jti`)가 달라지고, `refresh_token`은 해시에 고유 제약을 둔다. 재발급은 해시와 회원 ID가 일치하고 만료 전인 행을 교체한다. 로그아웃은 전달받은 값의 해시로만 행을 삭제한다.

<br>

## 4. 두 기기에서 확인한 결과

2026-12-16에 MockMvc와 Testcontainers의 MySQL 8.0.46으로 검증했다. 휴대폰과 PC는 동일한 회원 계정으로 만든 두 로그인이다. 실제 기기 두 대를 연결하지는 않았다.

| 순서 | 휴대폰에서 먼저 로그아웃 | PC에서 먼저 로그아웃 |
|---|---|---|
| 두 기기 로그인 | A0, B0 저장 | A0, B0 저장 |
| 재발급 | 휴대폰만 교체해 A1, B0 유지 | 두 기기 동시 교체로 A1, B1 유지 |
| 한쪽 로그아웃 | A1 제출 후 B0만 남음 | B1 제출 후 A1만 남음 |
| 로그아웃한 쪽의 Refresh 재사용 | A1 거부 · `401` | B1 거부 · `401` |
| 남은 쪽의 기존 Access로 내 정보 조회 | PC에서 `200 OK` | 휴대폰에서 `200 OK` |
| 남은 쪽의 Refresh로 재발급 | B0 → B1 · 새 Access로 조회 성공 | A1 → A2 · 새 Access로 조회 성공 |
| 마지막 로그인도 로그아웃 | B1 거부 · 저장된 행 0건 | A2 거부 · 저장된 행 0건 |

동시 재발급은 매회 두 기기에서 새로 로그인해 **10회 반복했고 20건 모두 성공했다.** 교체 전 A0와 B0는 각각 `401 INVALID_REFRESH_TOKEN`으로 거부됐다. DB에 남은 행은 응답에서 받은 Refresh의 해시, 회원 ID, 만료 시각까지 비교했다.

**로그아웃한 쪽의 Access 사본도 만료 전이면 조회에 성공했다.** [로그아웃의 범위](04-logout.md)는 해당 Refresh의 재발급 권한이다. 사용자가 로그아웃한 화면에서는 기존 Access를 다시 사용하지 않도록 클라이언트에서도 삭제한다.

### 테스트 실행

[기본 인증 테스트](README.md#기본-인증-테스트) 58건과 MySQL 통합 테스트 30건을 포함해 JWT, API 인증, 채팅 연결 인증 테스트 **138건이 모두 통과했다.** Docker를 실행한 뒤 저장소 루트에서 다음 명령으로 같은 범위를 확인할 수 있다.

```sh
sh ./gradlew :common-jwt:test :server-api:test \
  --tests 'io.github.kift.server.api.auth.*' \
  --tests 'io.github.kift.server.api.config.SecurityConfigTest' \
  :server-chat:test --tests 'io.github.kift.server.chat.config.StompAuthChannelInterceptorTest' \
  --rerun-tasks --console=plain
```

<br>

## 5. 현재 지원하는 범위

서버가 구분하는 단위는 로그인 한 번이다. 같은 PC에서 두 번 로그인해도 두 개의 Refresh가 생긴다. 서버에 기기 이름이나 기기 ID를 저장하지 않으므로 로그인한 기기 목록을 표시하거나, PC에서 분실한 휴대폰을 골라 원격 로그아웃하는 기능은 없다.

| 파일 | 먼저 볼 부분 |
|---|---|
| [JWTUtil.java](../../common-jwt/src/main/java/io/github/kift/common/jwt/JWTUtil.java) | 같은 초에 발급해도 서로 다른 `jti` 생성 |
| [AuthTokenService.java](../../server-api/src/main/java/io/github/kift/server/api/auth/service/AuthTokenService.java) | 로그인마다 해시 저장, 재발급 시 교체, 로그아웃 시 제출한 값 회수 |
| [RefreshTokenRepository.java](../../domain/src/main/java/io/github/kift/domain/auth/repository/RefreshTokenRepository.java) | `deleteActive`와 `deleteByHash`의 삭제 조건 |
| [RefreshTokenStorageTest.java](../../server-api/src/test/java/io/github/kift/server/api/auth/RefreshTokenStorageTest.java) | 두 기기의 동시 재발급과 `assertIndependentLogout`의 양방향 검증 |

[6단계 동시 재발급](06-concurrency.md) · [단계별 결과](README.md) · [전체 로드맵](plan.md)
