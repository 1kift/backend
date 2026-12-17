# 4단계 · 현재 로그인에서 받은 Refresh Token 회수하기

> **한 줄 요약**
>
> 로그아웃은 제출한 Refresh Token으로 새 Access Token을 받는 길을 막는다. 이미 발급된 Access Token은 원래 만료 시각까지 유효하다.

| 구분 | 내용 |
|---|---|
| 목표 | 같은 회원이 두 번 로그인한 뒤 A에서 로그아웃해도 B에서는 재발급이 가능하다. |
| 변경 | [3단계](03-refresh-storage.md)에서 직접 호출했던 `RefreshTokenStore.revoke`를 로그아웃 API에 연결한다. |
| 유지 | Access Token 유효기간 10분, Refresh Token 유효기간 60분 |
| 다음 | 재발급에 사용한 Refresh Token을 언제 교체할지 살펴본다. |

<br>

## 1. 14시 5분에 로그아웃하면 어떻게 될까?

같은 회원이 14시에 휴대폰에서 로그인해 토큰 A를 받고, 14시 1분에 PC에서 로그인해 토큰 B를 받았다. 휴대폰은 A만 제출한다. 서버가 기기 이름을 따로 관리할 필요는 없다.

```mermaid
sequenceDiagram
    participant A as 휴대폰
    participant S as API 서버
    participant DB as MySQL
    participant B as PC
    Note over A,B: 같은 회원의 Refresh A와 B가 저장된 상태
    A->>S: POST /api/v1/auth/logout
    S->>DB: Refresh A의 해시로 삭제
    DB-->>S: A 삭제 완료 · B 유지
    S-->>A: 200 OK
    A->>A: 보관한 두 토큰 삭제
    Note over A,S: 테스트에서 보관한 A 사본으로 확인
    A->>S: Refresh A로 재발급 요청
    S-->>A: 401 INVALID_REFRESH_TOKEN
    B->>S: Refresh B로 재발급 요청
    S-->>B: 200 OK · 새 Access Token
```

<br>

## 2. 요청과 응답

**요청** · `POST /api/v1/auth/logout` · `Content-Type: application/json`

```json
{
  "refreshToken": "<현재 로그인 응답의 data.refreshToken>"
}
```

**응답** · `200 OK`

```json
{
  "success": true
}
```

Access Token이 만료됐거나 `Authorization` 헤더가 없어도 로그아웃할 수 있다. 삭제 대상은 본문으로 보낸 값의 SHA-256 해시와 일치하는 한 행이다. 클라이언트는 성공 후 보관한 Access Token과 Refresh Token을 모두 지운다.

이미 처리된 요청을 다시 보내도 같은 결과를 받는다. 이 응답 정책은 [RFC 7009 2.2절](https://www.rfc-editor.org/rfc/rfc7009.html#section-2.2)을 참고했다. 요청과 응답에는 프로젝트의 JSON 형식을 사용한다.

> **반드시 로그인에서 받은 `data.refreshToken`을 보낸다.** Access Token을 잘못 보내도 응답은 `200`이다. 제출한 값과 일치하는 행이 없어 원래 Refresh Token이 그대로 남는다.

<br>

## 3. 로그아웃이 끝나도 내 정보가 조회되는 이유

`POST /api/v1/auth/reissue`는 MySQL에 저장된 Refresh Token 기록을 확인한다. 반면 `GET /api/v1/users/me`는 Access Token과 활성 회원을 확인한다. 이 두 경로의 차이가 로그아웃 뒤에 드러난다.

```mermaid
flowchart TD
    L["14시 05분 · 로그아웃 성공"] --> R["Refresh A로 재발급"]
    L --> A["기존 Access A로 내 정보 조회"]
    R --> N["저장 기록 없음"]
    N --> X["401 INVALID_REFRESH_TOKEN"]
    A --> D{"Access A의 만료 시각이<br/>지났는가?"}
    D -->|14시 06분 · 만료 전| O["200 OK"]
    D -->|14시 11분 · 만료 후| E["401 TOKEN_EXPIRED"]
    style X fill:#ffe4df,stroke:#b3412c,color:#702214
    style E fill:#ffe4df,stroke:#b3412c,color:#702214
    style O fill:#dcfce7,stroke:#23804a,color:#14532d
```

그림은 회원이 활성 상태이고 14시에 받은 Access Token을 그대로 보관한 경우다. 14시 5분에 로그아웃해도 원래 만료 시각인 14시 10분까지 약 5분이 남는다. 그래서 클라이언트에서도 두 토큰을 지워야 한다.

<br>

## 4. 로그인과 재발급에는 검증이 있는데 로그아웃은 왜 바로 삭제할까?

재발급은 새 Access Token을 발급하므로 JWT의 서명과 만료, 회원 상태, 저장 기록을 모두 확인한다. 로그아웃에서는 전달받은 문자열의 해시로 일치하는 행만 삭제한다. 요청에 포함된 회원 ID나 JWT 내용으로 삭제 대상을 정하지 않는다.

| 요청 또는 상황 | 서버 응답 | 결과 |
|---|---|---|
| 저장된 Refresh A 제출 | `200 OK` | A만 삭제 |
| 같은 A로 한 번 더 요청 | `200 OK` | 남아 있는 B 유지 |
| 만료됐거나 등록되지 않은 값 | `200 OK` | 일치하는 행이 있으면 삭제 |
| `refreshToken` 누락, null, 공백 | `400 INVALID_INPUT` | 저장소 호출 전 거부 |
| 깨진 JSON | `400 INVALID_JSON` | 저장소 호출 전 거부 |
| DB 장애 | `500 INTERNAL_ERROR` | 회수 성공을 확인할 수 없음 |

응답이 유실되거나 DB 장애가 발생했다면 같은 Refresh Token으로 다시 요청할 수 있다.

<br>

## 5. 실제로 확인한 결과

MySQL 8.0 테스트 컨테이너에서 같은 회원으로 두 번 로그인한 뒤 MockMvc로 로그아웃 API를 호출했다.

| 순서 | 요청 | 응답 | 남은 행 |
|:---:|---|---|:---:|
| 1 | A와 B 로그인 | 각각 `200 OK` | 2 |
| 2 | A 로그아웃 | `200 OK` | 1 |
| 3 | A로 재발급 | `401 INVALID_REFRESH_TOKEN` | 1 |
| 4 | A 로그아웃 재시도 | `200 OK` | 1 |
| 5 | B로 재발급 | `200 OK` | 1 |
| 6 | 만료 전 Access A로 내 정보 조회 | `200 OK` | 1 |

만료 후 동작은 10분을 기다리는 대신 같은 테스트 회원의 만료된 Access Token을 따로 만들어 검증했다. 해당 토큰을 헤더에 붙여도 로그아웃은 성공했고, 내 정보 조회는 `401 TOKEN_EXPIRED`로 거부됐다.

2026-12-16에 [기본 인증 테스트](README.md#기본-인증-테스트) 58건과 [MySQL 통합 테스트](03-refresh-storage.md#4-검증-결과) 6건을 포함해 JWT, API 인증, 채팅 연결 인증 테스트 **114건이 모두 통과했다.**

<br>

## 6. 한계와 다음 단계

4단계까지는 로그아웃하기 전 같은 Refresh Token으로 여러 번 재발급할 수 있었다. [5단계](05-rotation.md)부터는 재발급 때마다 Refresh Token을 교체하므로 로그아웃할 때도 가장 최근 응답에서 받은 값을 사용한다.

| 파일 | 먼저 볼 부분 |
|---|---|
| [AuthController.java](../../server-api/src/main/java/io/github/kift/server/api/auth/controller/AuthController.java) | `POST /api/v1/auth/logout`과 공통 성공 응답 |
| [RefreshTokenRequest.java](../../server-api/src/main/java/io/github/kift/server/api/auth/dto/RefreshTokenRequest.java) | 재발급과 로그아웃에 공통으로 쓰는 요청 본문 |
| [AuthTokenService.java](../../server-api/src/main/java/io/github/kift/server/api/auth/service/AuthTokenService.java) | `logout`에서 `RefreshTokenStore.revoke` 호출 |
| [SecurityConfigTest.java](../../server-api/src/test/java/io/github/kift/server/api/config/SecurityConfigTest.java) | 만료 토큰, 잘못된 본문, 저장소 장애 응답 |
| [RefreshTokenStorageTest.java](../../server-api/src/test/java/io/github/kift/server/api/auth/RefreshTokenStorageTest.java) | 중복 로그아웃, 다른 로그인 유지, 기존 Access 사용 확인 |

[이전 단계](03-refresh-storage.md) · [단계별 결과](README.md) · [5단계로 이동](05-rotation.md)
