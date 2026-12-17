# 1단계 · 로그인할 때 두 토큰 발급하기

> **한 줄 요약**
>
> 한 번 로그인하면 Access Token과 Refresh Token을 함께 받는다. 내 정보 조회에는 여전히 Access Token만 쓸 수 있다.

| 구분 | 내용 |
|---|---|
| 목표 | Access Token이 만료된 뒤에도 유효한 Refresh Token을 클라이언트에 전달한다. |
| 변경 | 로그인 성공 응답에 `data.refreshToken`을 추가한다. |
| 유효기간 | Access 10분, Refresh 60분 |
| 다음 | 유효한 Refresh Token으로 새 Access Token을 받는다. |

<br>

## 1. 지난 단계의 문제

[0단계](00-access-only.md)에서 14시에 로그인한 회원은 14시 11분에 내 정보를 조회할 수 없었다. 로그인할 때 받은 유일한 토큰이 만료됐기 때문이다.

이번에는 같은 로그인을 한 뒤 **14시 11분에 무엇이 남아 있는지** 확인한다.

<br>

## 2. 로그인 응답과 시간축

```mermaid
flowchart TD
    A["POST /api/v1/auth/login"] --> D["JWTAuthenticationFilter"]
    D --> B{"인증 성공?"}
    B -->|아니요| C["실패 응답 · 토큰 없음"]
    B -->|예| R["200 OK · 로그인 응답"]
    R --> E["data.accessToken<br/>0단계부터 발급"]
    R --> F["data.refreshToken<br/>1단계에서 추가"]
    E --> G["내 정보 조회에 사용"]
    F --> H["2단계 재발급에 사용 예정"]
    style E fill:#e0f2fe,stroke:#0369a1,color:#0c4a6e
    style F fill:#dcfce7,stroke:#23804a,color:#14532d
```

두 토큰을 14시에 발급한 예시다. 0단계의 만료 설정을 그대로 적용하면 두 토큰 모두 14시 10분에 만료된다. 1단계에서는 Refresh Token의 유효기간만 늘린다.

```mermaid
gantt
    title 14시 로그인 이후 두 토큰의 유효기간
    dateFormat HH:mm
    axisFormat %H:%M
    tickInterval 10minute
    Access Token  :active, access, 14:00, 10m
    Refresh Token :refresh, 14:00, 60m
    내 정보 재조회 :milestone, retry, 14:11, 0m
```

| 시각 | Access Token | Refresh Token | 내 정보 조회 |
|---|---|---|---|
| 14시 01분 | 유효 | 유효 | Access로 `200 OK` |
| 14시 11분 | 만료 | 유효 | 기존 Access로 `401 TOKEN_EXPIRED` |
| 15시 01분 | 만료 | 만료 | 다시 로그인 필요 |

**14시 10분부터 15시까지 50분**이 두 토큰의 차이다. 이 구간에 새 Access Token을 받는 동작은 2단계에서 구현한다.

<br>

## 3. 무엇을 어떻게 전달할까?

기존 로그인은 JSON을 반환한다. 이 프로젝트의 API 테스트에서는 응답에서 토큰을 직접 꺼내 요청 헤더를 구성한다.

| 전달 방법 | 클라이언트에서 달라지는 점 |
|---|---|
| JSON 응답 본문 | 두 값을 명시적으로 읽고 요청마다 어떤 값을 보낼지 선택한다. 브라우저에서는 응답을 처리하는 스크립트가 두 값 모두를 읽을 수 있다. |
| HttpOnly 쿠키 | 브라우저가 조건에 맞는 요청에 쿠키를 보낸다. 브라우저와 API의 배포 주소, 쿠키 전송 범위, CSRF 대응을 함께 정해야 한다. |

이번 실습에서는 **JSON**을 선택한다. 기존 `data.accessToken`을 읽는 코드를 그대로 두고 두 토큰을 각각 내 정보 조회에 보내 결과를 비교할 수 있다. 브라우저에 토큰을 저장하는 방식은 이 단계에서 정하지 않는다.

기존 Access 유효기간 10분을 유지하고, 한 시간 안에 두 만료 시점을 비교하도록 Refresh는 60분으로 정한다. 시간은 `server-api`의 `kift.jwt` 설정에서 분 단위로 조정한다.

```json
{
  "success": true,
  "data": {
    "accessToken": "<Access Token>",
    "refreshToken": "<Refresh Token>"
  }
}
```

<br>

## 4. 같은 로그인에서 받은 두 토큰으로 확인한 결과

`SecurityConfigTest`에서 로그인 응답을 읽어 두 토큰을 각각 `Authorization: Bearer <토큰>`에 넣었다. 두 요청 모두 `GET /api/v1/users/me`로 보냈다.

| 확인한 값 | Access Token | Refresh Token |
|---|---|---|
| 회원 식별자(`sub`) | 로그인한 회원의 이메일 | 같은 이메일 |
| 용도(`type`) | `access` | `refresh` |
| 발급부터 만료까지(`exp - iat`) | 10분 | 60분 |
| 내 정보 조회 | ✅ `200 OK` | ❌ `401 INVALID_TOKEN` |

**유효기간이 남아 있어도 용도가 다르면 인증에 실패한다.** `JWTVerificationFilter`가 호출하는 `parseAccessToken`은 `type=access`만 허용한다. Refresh Token에는 이름, 닉네임, 권한도 담지 않는다.

| 로그인 조건 | 응답 | 토큰 |
|---|---|---|
| 올바른 이메일과 비밀번호 | `200 OK` | 두 토큰 발급 |
| 만료된 Access Token이 헤더에 남아 있고 로그인 정보는 올바름 | `200 OK` | 두 토큰 발급 |
| 비밀번호 불일치 또는 없는 계정 | `401 LOGIN_FAILED` | 없음 |
| 깨진 JSON 또는 비밀번호 누락 | `400 INVALID_LOGIN_REQUEST` | 없음 |
| 회원 조회 중 내부 오류 | `500 INTERNAL_ERROR` | 없음 |

2026-12-16에 [기본 인증 테스트](README.md#기본-인증-테스트) **43건이 모두 통과했다.** 기존 로그인 테스트에서 확인하는 항목을 늘렸다. `SecurityConfigTest`는 서명 키만 테스트용으로 바꾸고, 서버 설정으로 발급된 토큰의 서명과 시간 값을 검증한다.

<br>

## 5. 14시 11분에 아직 할 수 없는 일

1단계까지는 Refresh Token이 남아 있어도 이를 받을 재발급 API가 없어 다시 로그인해야 내 정보를 볼 수 있었다.

- [x] [2단계](02-reissue.md)에서 Refresh Token의 서명, 만료, 타입과 회원 상태를 확인한다.
- [x] 새 Access Token으로 같은 조회를 다시 시도해 `200 OK`를 확인한다.
- [x] 만료되거나 잘못된 Refresh Token으로는 새 토큰이 나오지 않는지 확인한다.

<br>

## 6. 관련 코드

| 파일 | 먼저 볼 부분 |
|---|---|
| [JWTAuthenticationFilter.java](../../server-api/src/main/java/io/github/kift/server/api/auth/filter/JWTAuthenticationFilter.java) | 인증 성공 시 같은 회원 정보로 두 토큰 발급 |
| [LoginResponse.java](../../server-api/src/main/java/io/github/kift/server/api/auth/dto/LoginResponse.java) | 로그인 응답의 두 필드 |
| [JWTUtil.java](../../common-jwt/src/main/java/io/github/kift/common/jwt/JWTUtil.java) | 기존 `createRefreshToken`과 `parseAccessToken`의 역할 구분 |
| [application.yaml](../../server-api/src/main/resources/application.yaml) | 두 유효기간 설정 |
| [SecurityConfigTest.java](../../server-api/src/test/java/io/github/kift/server/api/config/SecurityConfigTest.java) | 실제 로그인 응답과 보호 API의 접근 결과 검증 |

[이전 단계](00-access-only.md) · [단계별 결과](README.md) · [2단계로 이동](02-reissue.md)
