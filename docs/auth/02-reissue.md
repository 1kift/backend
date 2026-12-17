# 2단계 · 비밀번호 없이 Access Token 재발급하기

> **한 줄 요약**
>
> 내 정보 조회가 `401 TOKEN_EXPIRED`로 실패하면 클라이언트가 Refresh Token으로 새 Access Token을 받아 같은 요청을 한 번 더 보낸다.

| 구분 | 내용 |
|---|---|
| 목표 | 14시에 로그인한 회원이 14시 11분에도 비밀번호 없이 내 정보를 조회한다. |
| 변경 | `POST /api/v1/auth/reissue`에서 Access Token만 새로 발급한다. |
| 한계 | 활성 회원의 Refresh Token은 만료 전까지 여러 번 쓸 수 있다. |
| 다음 | 서버에서 특정 Refresh Token의 재발급 권한을 회수한다. |

<br>

## 1. 14시 11분에 무엇이 달라질까?

[1단계](01-refresh-issue.md)에서는 Refresh Token이 남아 있어도 쓸 곳이 없었다. 이번에는 만료된 Access Token으로 실패한 시점부터 이어서 본다.

```mermaid
sequenceDiagram
    participant C as 클라이언트
    participant S as API 서버
    participant DB as 회원 DB
    Note over C,S: 14시 00분 · 로그인
    C->>S: POST /api/v1/auth/login
    S-->>C: Access 10분 + Refresh 60분
    Note over C,S: 14시 11분 · Access 만료
    C->>S: GET /api/v1/users/me
    S-->>C: 401 TOKEN_EXPIRED
    C->>S: POST /api/v1/auth/reissue
    S->>S: 본문의 Refresh Token 검증
    S->>DB: 이메일로 활성 회원 조회
    DB-->>S: 최신 회원 정보와 권한
    S-->>C: 200 OK · 새 Access Token
    C->>S: 새 Access로 GET /api/v1/users/me
    S-->>C: 200 OK · 내 정보
```

재발급 요청과 조회 재시도는 **클라이언트의 역할**이다. 서버는 실패한 원래 요청을 자동으로 실행하지 않는다.

<br>

## 2. 요청과 응답

**요청** · `POST /api/v1/auth/reissue` · `Content-Type: application/json`

```json
{
  "refreshToken": "<로그인 응답의 data.refreshToken>"
}
```

**응답** · `200 OK`

```json
{
  "success": true,
  "data": {
    "accessToken": "<새 Access Token>"
  }
}
```

2~4단계에서는 로그인에서 받은 Refresh Token을 그대로 보관한다. 14시 11분에 재발급하면 새 Access Token은 14시 21분에 만료되고, 최초 Refresh Token은 여전히 15시에 만료된다. [5단계부터는 두 토큰을 모두 교체한다](05-rotation.md).

<br>

## 3. 서버는 무엇을 확인할까?

1. `AuthController`가 요청 본문의 `refreshToken`을 받는다. 기존 공개 경로인 `/api/v1/auth/**`에 속하므로 Access Token이 없거나 만료되어도 요청할 수 있다.
2. `JWTUtil.parseRefreshToken`이 서명, 만료 시각(`exp`), 용도(`type=refresh`), 이메일(`sub`)을 검증한다. 검증이 끝나야 회원을 조회한다.
3. `AuthTokenService`가 `findByEmailAndDeletedFalse`로 활성 회원을 찾는다. 현재 이름, 닉네임, 권한으로 로그인과 동일한 형식의 Access Token을 만든다.

같은 회원에게 같은 초에 토큰을 두 번 발급하면 발급 시각과 만료 시각이 같을 수 있다. 새로 만드는 JWT마다 고유 ID(`jti`)를 넣어 이때도 토큰 값이 달라지도록 했다. 기존 토큰에 `jti`가 없어도 검증할 수 있다.

<br>

## 4. 테스트 결과

`SecurityConfigTest`에서 로그인 응답의 Refresh Token을 사용했다. 10분을 기다리는 대신 같은 회원의 만료된 Access Token을 만들어 첫 요청의 실패를 재현했다. 회원 저장소는 테스트 대역으로 두고 필터, 컨트롤러, 토큰 서비스와 JWT 검증 코드는 실제 구현을 실행했다.

| 상황 | 확인한 결과 |
|---|---|
| 만료된 Access로 내 정보 조회 → 재발급 → 새 Access로 재시도 | `401 TOKEN_EXPIRED` → `200` → `200` |
| 로그인 이후 회원 정보와 권한 변경 | 새 Access에 변경된 이름, 닉네임, 권한 반영 |
| 같은 Refresh로 연속 두 번 요청 | 두 요청 모두 성공하고 서로 다른 Access 발급 |
| 본문에서 `refreshToken` 누락 또는 공백 | `400 INVALID_INPUT` |
| 만료, 서명 변조, 잘못된 형식, Access를 Refresh로 제출 | 회원 조회 없이 `401 INVALID_REFRESH_TOKEN` |
| 탈퇴한 회원 | `401 INVALID_REFRESH_TOKEN` |
| 회원 조회 중 서버 장애 | `500 INTERNAL_ERROR` |

**2026-12-16 검증 결과** · [기본 인증 테스트](README.md#기본-인증-테스트) 51건이 통과했다. 공통 JWT, API 인증 전반, 채팅 연결 인증까지 범위를 넓혀 실행한 결과는 기본 테스트를 포함해 총 **101건 통과**다.

> 재발급이 `401 INVALID_REFRESH_TOKEN`으로 실패하면 클라이언트는 재발급을 반복하지 않고 다시 로그인하도록 안내한다. 회원 조회 장애는 서버 오류로 구분한다.

<br>

## 5. 같은 Refresh Token을 계속 쓸 수 있는 이유

2단계에서 서버는 회원 DB를 조회하지만 **발급한 Refresh Token을 따로 기록하지 않는다.** 같은 토큰으로 두 번째 요청을 보내도 서명이 맞고, 아직 만료되지 않았고, 회원이 활성 상태라면 다시 발급한다.

클라이언트에서 토큰을 지워도 다른 곳에 남은 복사본 하나만 골라 무효화할 수 없다. 다음 단계에서는 이 상황을 재현한 뒤 서버가 재발급을 거부할 수 있도록 저장소를 추가한다.

<br>

## 6. 관련 코드

| 파일 | 먼저 볼 부분 |
|---|---|
| [AuthController.java](../../server-api/src/main/java/io/github/kift/server/api/auth/controller/AuthController.java) | `POST /api/v1/auth/reissue` 요청과 응답 |
| [AuthTokenService.java](../../server-api/src/main/java/io/github/kift/server/api/auth/service/AuthTokenService.java) | 로그인과 재발급의 공통 발급 로직, 활성 회원 조회 |
| [JWTUtil.java](../../common-jwt/src/main/java/io/github/kift/common/jwt/JWTUtil.java) | `parseRefreshToken`과 토큰별 `jti` 부여 |
| [SecurityConfigTest.java](../../server-api/src/test/java/io/github/kift/server/api/config/SecurityConfigTest.java) | 재발급 성공, 실패, 같은 Refresh 재사용과 내 정보 조회 재시도 |

[이전 단계](01-refresh-issue.md) · [단계별 결과](README.md) · [3단계로 이동](03-refresh-storage.md)
