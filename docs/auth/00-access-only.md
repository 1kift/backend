# 0단계 · Access Token이 만료되면 어떻게 될까?

> **한 줄 요약**
>
> 로그인할 때 받은 Access Token이 만료되면 내 정보 조회가 `401 TOKEN_EXPIRED`로 실패한다. 지금은 다시 로그인해야 새 토큰을 받을 수 있다.

| 구분 | 내용 |
|---|---|
| 목표 | 같은 토큰으로 만료 전후의 내 정보 조회 결과를 비교한다. |
| 문제 | 기본 설정에서 로그인한 지 10분이 지나면 보호 API를 계속 사용할 수 없다. |
| 원인 | 로그인 응답에는 Access Token만 있고, 비밀번호 없이 재발급받을 API가 없다. |
| 다음 | 로그인 시 두 토큰을 발급하고 유효기간을 다르게 설정한다. |

<br>

## 1. 이번 단계의 목표

오후 2시에 로그인한 회원이 2시 1분과 2시 11분에 내 정보를 조회한다. 두 번 모두 같은 Access Token을 보낸다. 두 번째 요청은 어디에서 막힐까?

이 문서는 0단계 당시 `server-api`의 동작을 기록한다. 이후의 변경은 [1단계 문서](01-refresh-issue.md)에서 확인할 수 있다.

<br>

## 2. 로그인부터 만료까지

```mermaid
sequenceDiagram
    participant C as 클라이언트
    participant S as API 서버
    participant DB as 회원 DB
    Note over C,S: 14시 00분 · 로그인
    C->>S: POST /api/v1/auth/login
    S->>DB: 이메일로 활성 회원 조회
    DB-->>S: 회원 정보
    S->>S: 비밀번호 확인 후 Access Token 발급
    S-->>C: 200 OK · data.accessToken
    Note over C,S: 14시 01분 · 유효한 토큰
    C->>S: GET /api/v1/users/me
    S->>S: 서명, 만료 시간, 토큰 타입 검증
    S->>DB: 활성 회원과 현재 권한 확인
    DB-->>S: 회원 정보
    S-->>C: 200 OK · 내 정보
    Note over C,S: 14시 11분 · 같은 토큰으로 재요청
    C->>S: GET /api/v1/users/me
    S->>S: 만료 확인 후 인증 없이 접근 권한 검사
    S-->>C: 401 Unauthorized · TOKEN_EXPIRED
```

로그인은 `JWTAuthenticationFilter`가 처리한다. 이메일과 비밀번호를 확인한 뒤 `createAccessToken(...)`을 호출하고 응답의 `data.accessToken`에 담는다.

내 정보를 조회할 때 클라이언트는 `Authorization: Bearer <accessToken>` 헤더를 보낸다. `JWTVerificationFilter`는 토큰이 유효하면 이메일(`sub`)로 활성 회원을 다시 찾고 DB에서 읽은 권한으로 인증 정보를 설정한다.

> **14시 1분의 조회는 만료 시각을 늦추지 않는다.** 발급 시 정해진 만료 시각(`exp`)은 그대로다. 만료 이후 보호 API를 호출할 때 재로그인이 필요해진다.

<br>

## 3. 요청별 테스트 결과

| 요청 | 보낸 토큰 | 확인한 응답 |
|---|---|---|
| `POST /api/v1/auth/login` · 올바른 로그인 정보 | 없음 | ✅ `200` · `data.accessToken` 발급 |
| `GET /api/v1/users/me` | 유효한 Access Token | ✅ `200` |
| `GET /api/v1/users/me` | 만료된 Access Token | ❌ `401 TOKEN_EXPIRED` |
| `GET /api/v1/users/me` | 없음 | ❌ `401 UNAUTHORIZED` |
| `GET /api/v1/users/me` | 테스트에서 생성한 유효한 Refresh Token | ❌ `401 INVALID_TOKEN` |
| `GET /api/v1/auth/check/email?value=new@kift.io` | 만료된 Access Token | ✅ `200` · 이메일 중복 확인 성공 |

✅와 ❌는 요청의 허용과 거부를 나타낸다. 거부된 요청도 예상한 HTTP 상태와 `error.code`가 일치해 테스트를 통과했다.

2026-12-16에 실행한 [기본 인증 테스트](README.md#기본-인증-테스트) **43건이 모두 통과했다.** `JWTUtilTest` 8건, `JWTVerificationFilterTest` 6건, `SecurityConfigTest` 29건이다.

<details>
<summary>테스트에서 10분을 기다리지 않고 만료를 확인하는 방법</summary>

0단계의 `SecurityConfigTest`는 테스트용 유효기간을 Access 30분, Refresh 60분으로 지정했다. 만료 시나리오에서는 `expiredToken()`으로 만료 시각이 이미 60초 지난 토큰을 만들어 서명한다.

이 테스트로 확인한 것은 **만료된 요청의 처리 결과**다. 위 시간 예시의 10분은 [서버 기본 설정](../../server-api/src/main/resources/application.yaml)에서 확인했다.

</details>

<br>

## 4. 같은 만료 토큰인데 왜 공개 API는 성공할까?

`JWTVerificationFilter`는 만료를 감지하면 요청에 `TOKEN_EXPIRED`를 기록하고 다음 필터로 넘긴다. 이후 `AuthorizationFilter`가 해당 경로에 인증이 필요한지 판단한다.

```mermaid
flowchart TD
    A["만료된 Access Token"] --> B["JWTVerificationFilter"]
    B --> C["TOKEN_EXPIRED 기록<br/>인증 없이 진행"]
    C --> D{"AuthorizationFilter<br/>인증이 필요한 경로인가?"}
    D -->|예 · 내 정보| E["접근 거부"]
    E --> F["JwtAuthenticationEntryPoint"]
    F --> G["401 TOKEN_EXPIRED"]
    D -->|아니요 · 이메일 중복 확인| H["컨트롤러에서 요청 처리"]
    H --> I["200 OK"]
    style G fill:#ffe4df,stroke:#b3412c,color:#702214
    style I fill:#dcfce7,stroke:#23804a,color:#14532d
```

내 정보 조회는 인증이 필요해 컨트롤러에 도달하지 못한다. 이메일 중복 확인은 공개 경로라 인증 없이도 처리된다. 같은 이유로 만료된 토큰이 헤더에 남아 있어도 올바른 로그인 정보로 다시 로그인할 수 있다.

<br>

## 5. Refresh Token을 추가하면 바로 해결될까?

`JWTUtil`에는 이미 `createRefreshToken(email)`이 있다. 하지만 로그인에서 호출하지 않고, 재발급 요청을 받아 Refresh Token을 검증하는 경로도 없다.

두 토큰을 지금 설정 그대로 동시에 발급한다고 가정해 보자.

| 기본 설정 | 14시 00분에 발급 | 14시 11분에 내 정보 조회 |
|---|---|---|
| `access-exp-min: 10` | 14시 10분 만료 | 이미 만료됨 |
| `refresh-exp-min: 10` | 14시 10분 만료 | 이미 만료됨 |

두 토큰이 함께 만료되면 새 Access Token을 받을 시간이 없다. **Access Token은 만료됐지만 Refresh Token은 유효한 구간**이 있어야 한다.

- [x] [1단계](01-refresh-issue.md)에서 두 토큰의 유효기간과 전달 방식을 정하고, 로그인 성공 시 함께 발급한다.
- [x] [2단계](02-reissue.md)에서 Refresh Token을 검증해 새 Access Token을 발급하고, 같은 내 정보 조회를 다시 시도한다.

<br>

## 6. 관련 코드

| 파일 | 먼저 볼 부분 |
|---|---|
| [JWTAuthenticationFilter.java](../../server-api/src/main/java/io/github/kift/server/api/auth/filter/JWTAuthenticationFilter.java) | `successfulAuthentication`에서 로그인 응답 생성 |
| [JWTUtil.java](../../common-jwt/src/main/java/io/github/kift/common/jwt/JWTUtil.java) | 두 토큰의 생성 메서드와 `parseAccessToken`의 타입 검사 |
| [JWTVerificationFilter.java](../../server-api/src/main/java/io/github/kift/server/api/auth/filter/JWTVerificationFilter.java) | `authenticate`에서 인증 성공 처리와 실패 사유 기록 |
| [SecurityConfig.java](../../server-api/src/main/java/io/github/kift/server/api/config/SecurityConfig.java) | 공개 경로와 인증이 필요한 경로 구분 |
| [JwtAuthenticationEntryPoint.java](../../server-api/src/main/java/io/github/kift/server/api/auth/handler/JwtAuthenticationEntryPoint.java) | `commence`에서 실패 사유를 읽어 401 응답 생성 |

[단계별 결과](README.md) · [1단계로 이동](01-refresh-issue.md)
