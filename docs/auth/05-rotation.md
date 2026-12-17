# 5단계 · 재발급할 때마다 Refresh Token 교체하기

> **한 줄 요약**
>
> Refresh A로 재발급에 성공하면 Access Token과 Refresh B를 함께 받는다. A는 그때부터 재발급에 쓸 수 없다.

| 구분 | 내용 |
|---|---|
| 목표 | 같은 Refresh Token으로 두 번째 재발급을 요청하면 거부한다. |
| 변경 | `POST /api/v1/auth/reissue` 응답에 `data.refreshToken`을 추가한다. |
| 유지 | 최초 로그인에서 정한 Refresh 만료 시각과 Access 유효기간 10분 |
| 다음 | [같은 Refresh Token으로 다섯 요청이 동시에 들어오는 경우](06-concurrency.md)를 확인한다. |

<br>

## 1. 같은 토큰으로 두 번 요청하면?

[4단계](04-logout.md)에서는 로그아웃하거나 만료되기 전까지 A를 계속 썼다. 5단계에서는 첫 요청이 성공하면 서버와 클라이언트가 모두 A를 B로 교체한다.

```mermaid
flowchart TD
    A["Refresh A로 첫 재발급"] -->|4단계| B["새 Access 발급<br/>A 유지"]
    A -->|5단계| C["새 Access와 Refresh B 발급<br/>A 회수"]
    B --> D["A로 다시 요청"]
    C --> E["A로 다시 요청"]
    C --> F["B로 다음 요청"]
    D --> G["200 OK"]
    E --> H["401 INVALID_REFRESH_TOKEN"]
    F --> I["200 OK<br/>새 Access와 Refresh C 발급"]
    style H fill:#ffe4df,stroke:#b3412c,color:#702214
    style I fill:#dcfce7,stroke:#23804a,color:#14532d
```

<br>

## 2. 클라이언트에서 바뀌는 부분

**요청** · `POST /api/v1/auth/reissue` · `Content-Type: application/json`

```json
{
  "refreshToken": "<Refresh A>"
}
```

**응답** · `200 OK`

```json
{
  "success": true,
  "data": {
    "accessToken": "<새 Access Token>",
    "refreshToken": "<Refresh B>"
  }
}
```

클라이언트는 응답의 **두 토큰을 함께 교체**한 뒤 새 Access Token으로 원래 요청을 재시도한다. 이후 재발급과 로그아웃에는 B를 보낸다. A로 로그아웃하면 이미 삭제된 값을 제출한 것이므로 B는 남는다.

<br>

## 3. 교체할 때마다 60분을 다시 줄까?

매번 60분을 새로 주면 재발급으로 로그인 시간을 계속 연장할 수 있다. 이번 단계에서는 기존 로그인과 같은 시간 범위에서 교체 효과를 비교하기 위해 최초 만료 시각을 유지한다.

| 요청 시각 | 받은 Access 만료 | 받은 Refresh 만료 | 교체 결과 |
|---|---|---|---|
| 14시 00분 로그인 | 14시 10분 | A · 15시 00분 | A 저장 |
| 14시 11분 A로 재발급 | 14시 21분 | B · 15시 00분 | A → B |
| 14시 22분 B로 재발급 | 14시 32분 | C · 15시 00분 | B → C |

15시는 재발급 가능 시간의 끝이다. 14시 59분에 받은 Access Token은 자체 만료 시각인 15시 09분까지 유효하다.

<br>

## 4. A 삭제와 B 저장은 어떻게 묶을까?

기존에는 MySQL에 A가 있는지 확인하고 Access Token만 만들었다. 이제는 **조건에 맞는 A를 한 건 삭제한 요청만** 새 토큰을 만든다. `AuthTokenService.reissue`가 아래 작업을 한 트랜잭션으로 처리한다.

```mermaid
sequenceDiagram
    participant C as 클라이언트
    participant S as API 서버
    participant DB as MySQL
    C->>S: Refresh A로 재발급
    S->>S: 서명, 용도, 만료 시각 검증
    S->>DB: 활성 회원 조회
    S->>DB: 해시와 회원 ID가 맞고 만료 전인 A 삭제
    alt 삭제된 행이 없음
        DB-->>S: 0건
        S-->>C: 401 INVALID_REFRESH_TOKEN
    else 1건 삭제
        S->>DB: 새 Refresh B의 해시 저장
        alt 저장과 커밋 성공
            DB-->>S: B만 유지
            S-->>C: 200 · 새 Access와 Refresh B
        else 저장 실패
            S->>DB: 롤백
            DB-->>S: 기존 A 복구
            S-->>C: 500 INTERNAL_ERROR
        end
    end
```

새 JWT마다 발급 ID(`jti`)가 달라 같은 초에 교체해도 값이 바뀐다. DB에는 3단계에서 만든 테이블을 그대로 쓰며 같은 로그인에 대해 유효한 해시 한 건만 남긴다.

<br>

## 5. 테스트 결과

2026-12-16에 [기본 인증 테스트](README.md#기본-인증-테스트) 58건, [MySQL 통합 테스트](03-refresh-storage.md#4-검증-결과) 10건을 포함해 JWT, API 인증, 채팅 연결 인증 테스트 **118건이 모두 통과했다.**

| MySQL 8.0에서 확인한 상황 | 결과 |
|---|---|
| A → B 교체 후 A 재사용 | `401 INVALID_REFRESH_TOKEN` · B 유지 |
| 이전 A로 로그아웃 후 B로 재발급 | `200 OK` · B → C 교체 |
| 최신 C로 로그아웃 후 C 재사용 | 저장된 행 0건 · `401 INVALID_REFRESH_TOKEN` |
| 휴대폰에서 교체 후 로그아웃 | PC의 별도 Refresh로 재발급 성공 |
| 만료까지 5분 남은 A를 두 번 교체 | B, C의 `exp`와 최종 DB 만료 시각 모두 최초 A와 동일 |
| 새 해시 저장 실패 | `500 INTERNAL_ERROR` · 응답에 토큰 없음 · 기존 토큰으로 재시도 성공 |

저장 실패는 테스트에서 한 번만 다른 로그인에 이미 발급한 값이 나오도록 만들어 재현했다. MySQL의 `token_hash` 고유 제약 때문에 INSERT가 실패했고, 기존 행 두 건이 모두 남아 각각 다시 재발급할 수 있었다.

<br>

## 6. 응답만 사라지면 어떻게 될까?

DB 커밋 후 성공 응답이 유실되면 서버에는 B가 남고 클라이언트에는 A만 남는다. 이미 사용한 A로 다시 요청하면 `401`이므로 최신 토큰을 받지 못한 클라이언트는 다시 로그인해야 한다.

현재는 이전 토큰의 사용 이력을 따로 보관하지 않는다. A를 다시 보내면 그 요청을 거부하지만 B까지 자동으로 회수하지는 않는다. 다음 단계에서는 같은 A로 여러 요청이 동시에 들어오는 경우를 검증한다.

| 파일 | 먼저 볼 부분 |
|---|---|
| [JWTUtil.java](../../common-jwt/src/main/java/io/github/kift/common/jwt/JWTUtil.java) | 기존 만료 시각을 받아 새 Refresh Token 생성 |
| [AuthTokenService.java](../../server-api/src/main/java/io/github/kift/server/api/auth/service/AuthTokenService.java) | `reissue`에서 기존 토큰 회수와 새 토큰 저장을 한 트랜잭션으로 처리 |
| [RefreshTokenRepository.java](../../domain/src/main/java/io/github/kift/domain/auth/repository/RefreshTokenRepository.java) | `deleteActive`의 해시, 회원 ID, 만료 조건 |
| [ReissueResponse.java](../../server-api/src/main/java/io/github/kift/server/api/auth/dto/ReissueResponse.java) | 클라이언트가 함께 갱신해야 하는 두 필드 |
| [RefreshTokenStorageTest.java](../../server-api/src/test/java/io/github/kift/server/api/auth/RefreshTokenStorageTest.java) | 교체, 재사용 거부, 만료 시각, 롤백 검증 |

[이전 단계](04-logout.md) · [단계별 결과](README.md) · [6단계 동시 재발급](06-concurrency.md)
