# Refresh Token 단계별 변화

14시에 로그인한 회원이 14시 11분에 다시 내 정보를 연다. **2단계**부터 비밀번호 없이 조회를 다시 시도할 수 있고, **5단계**부터 재발급할 때마다 Refresh도 교체한다.

| 함께 볼 단계 | 무엇이 달라졌나? |
|---|---|
| [0 · 만료](#0단계-만료) → [1 · 발급](#1단계-발급) | 로그인 응답에 60분짜리 Refresh가 생긴다. |
| [2 · 재발급](#2단계-재발급) → [3 · 저장](#3단계-저장) | 새 Access를 발급하기 전에 MySQL에 남은 기록도 확인한다. |
| [4 · 로그아웃](#4단계-로그아웃) → [5 · 교체](#5단계-교체) | 사용자가 로그아웃할 때뿐 아니라 재발급에 성공할 때도 이전 Refresh를 회수한다. |
| [6 · 동시 요청](#6단계-동시-요청) → [7 · 다중 기기](#7단계-다중-기기) | 같은 토큰으로 경쟁하면 한 요청만, 별도로 로그인한 두 기기는 각각 성공한다. |

각 그림은 해당 단계의 동작을 보여 준다. **A0 → A1**은 같은 로그인에서 Refresh를 한 번 교체했다는 뜻이다. **B0**은 다른 로그인에서 받은 Refresh다. 파일 링크는 현재 코드로 연결된다.

## 0단계 만료

같은 Access로 `GET /api/v1/users/me`를 호출해도 시간이 지나면 결과가 달라진다.

```mermaid
flowchart TD
    L["14시 로그인 · Access만 발급"] --> A["14시 09분 · 만료 전"]
    L --> B["14시 11분 · 만료 후"]
    A --> OK["200 OK<br/>내 정보 표시"]
    B --> X["401 TOKEN_EXPIRED<br/>다시 로그인"]
    style OK fill:#dcfce7,stroke:#23804a,color:#14532d
    style X fill:#ffe4df,stroke:#b3412c,color:#702214
```

**기준 동작 확인** · [JWTAuthenticationFilter](../../server-api/src/main/java/io/github/kift/server/api/auth/filter/JWTAuthenticationFilter.java)에서 로그인 응답을, [JWTVerificationFilter](../../server-api/src/main/java/io/github/kift/server/api/auth/filter/JWTVerificationFilter.java)에서 만료 처리를 추적했다. 코드 변경 없이 [기존 흐름](00-access-only.md)을 기록했다.

## 1단계 발급

로그인 응답에 `data.refreshToken`이 추가됐다. 14시 11분에도 Refresh는 유효하지만 아직 재발급을 요청할 API가 없다.

```mermaid
flowchart TD
    L["POST /api/v1/auth/login"] --> A["0단계 · 토큰 1개"]
    L --> B["1단계 · 토큰 2개"]
    A --> A1["Access · 14시 10분 만료"]
    B --> B1["Access · 14시 10분 만료"]
    B --> B2["Refresh · 15시 만료"]
    style B2 fill:#e0f2fe,stroke:#0369a1,color:#0c4a6e
```

**변경** · [LoginResponse](../../server-api/src/main/java/io/github/kift/server/api/auth/dto/LoginResponse.java)에 두 필드를 두고 로그인 필터에서 반환했다. [application.yaml](../../server-api/src/main/resources/application.yaml)에서 Refresh 유효기간을 10분에서 60분으로 늘렸다. [발급 시간축 보기](01-refresh-issue.md)

## 2단계 재발급

내 정보 조회가 만료로 실패하면 클라이언트가 A0으로 재발급을 요청하고 원래 조회를 한 번 더 보낸다.

```mermaid
flowchart TD
    E["14시 11분 · 401 TOKEN_EXPIRED"] --> A["1단계 · 다시 로그인"]
    E --> B["2단계 · A0으로<br/>POST /api/v1/auth/reissue"]
    A --> P["비밀번호 다시 입력"]
    B --> R["새 Access 발급 · A0 유지"]
    R --> G["새 Access로 조회 재시도<br/>200 OK"]
    style G fill:#dcfce7,stroke:#23804a,color:#14532d
```

**변경** · [AuthController](../../server-api/src/main/java/io/github/kift/server/api/auth/controller/AuthController.java)가 요청을 받고, [JWTUtil](../../common-jwt/src/main/java/io/github/kift/common/jwt/JWTUtil.java)이 Refresh를 검증한다. [AuthTokenService](../../server-api/src/main/java/io/github/kift/server/api/auth/service/AuthTokenService.java)가 활성 회원의 최신 정보로 Access를 발급한다. [재발급 응답 보기](02-reissue.md)

## 3단계 저장

서명과 만료 시각이 정상이고 회원도 활성 상태인 A0을 서버에서 회수하고 싶다면 어떤 기록이 필요할까?

```mermaid
flowchart TD
    A["A0으로 재발급 요청"] --> B["2단계 · JWT와 회원 검증"]
    A --> C["3단계 · 같은 검증 후<br/>MySQL에서 A0 해시 대조"]
    B --> D["개별 회수 기록 없음<br/>200 · 재발급"]
    C -->|유효한 행 1건| E["200 · 재발급"]
    C -->|회수 후 0건| F["401 INVALID_REFRESH_TOKEN"]
    style C fill:#e0f2fe,stroke:#0369a1,color:#0c4a6e
    style F fill:#ffe4df,stroke:#b3412c,color:#702214
```

**변경** · [RefreshTokenStore](../../server-api/src/main/java/io/github/kift/server/api/auth/service/RefreshTokenStore.java)가 원문을 SHA-256으로 해싱한다. [RefreshTokenEntity](../../domain/src/main/java/io/github/kift/domain/auth/entity/RefreshTokenEntity.java)와 [테이블 생성 SQL](../../database/v5-auth-refresh.sql)에 해시, 회원 ID, 만료 시각을 정의했다. [저장과 회수 보기](03-refresh-storage.md)

## 4단계 로그아웃

휴대폰에서 A0을 지운 뒤에도 사본이 남아 있다고 가정한다. 4단계부터 사용자가 직접 서버에 회수를 요청할 수 있다.

```mermaid
flowchart TD
    A["휴대폰에서 로그아웃"] --> B["3단계 · 앱에서만 A0 삭제"]
    A --> C["4단계 · A0으로<br/>POST /api/v1/auth/logout"]
    B --> D[("MySQL · A0 해시 유지")]
    C --> E[("MySQL · A0 해시 삭제")]
    D --> Y["A0 사본으로 재발급 · 200"]
    E --> N["A0 사본으로 재발급 · 401"]
    style N fill:#ffe4df,stroke:#b3412c,color:#702214
```

**변경** · [RefreshTokenRequest](../../server-api/src/main/java/io/github/kift/server/api/auth/dto/RefreshTokenRequest.java)를 재발급과 로그아웃에서 함께 사용한다. [AuthTokenService.logout](../../server-api/src/main/java/io/github/kift/server/api/auth/service/AuthTokenService.java#L58)이 제출한 토큰의 해시만 회수한다. **기존 Access는 만료 전까지 유효하다.** [로그아웃 전후 보기](04-logout.md)

## 5단계 교체

같은 A0으로 두 번 연속 재발급을 요청한다. 5단계부터는 첫 응답에서 받은 A1을 저장해야 다음에 재발급할 수 있다.

```mermaid
flowchart TD
    A["A0으로 첫 재발급"] --> B["4단계 · 새 Access만 반환<br/>A0 유지"]
    A --> C["5단계 · 새 Access와 A1 반환<br/>A0 삭제와 A1 저장을 함께 커밋"]
    B --> D["A0 다시 제출 · 200"]
    C --> E["A0 다시 제출 · 401"]
    C --> F["A1 제출 · 200<br/>A2로 교체"]
    style E fill:#ffe4df,stroke:#b3412c,color:#702214
    style F fill:#dcfce7,stroke:#23804a,color:#14532d
```

**변경** · [RefreshTokenRepository.deleteActive](../../domain/src/main/java/io/github/kift/domain/auth/repository/RefreshTokenRepository.java)가 유효한 행 한 건을 삭제한 경우에만 [ReissueResponse](../../server-api/src/main/java/io/github/kift/server/api/auth/dto/ReissueResponse.java)로 두 토큰을 반환한다. 14시에 로그인했다면 A0, A1, A2 모두 15시에 만료된다. [교체와 롤백 보기](05-rotation.md)

## 6단계 동시 요청

이번에는 다섯 요청이 A0의 JWT 검증을 모두 마친 뒤 동시에 교체를 시도한다.

```mermaid
flowchart TD
    A["동일한 A0으로 재발급 5건"] --> B["변경 전 · REPEATABLE READ"]
    A --> C["변경 후 · READ COMMITTED"]
    B --> D["A0 삭제와 A1 삽입이<br/>서로 잠금 해제를 기다림"]
    D --> E["첫 실험 10회 중 6회에<br/>500 오류 발생"]
    C --> F["A0 삭제 성공 1건<br/>나머지 4건은 삭제한 행 없음"]
    F --> G["매회 200 한 건 · 401 네 건<br/>A1 해시 한 건 유지"]
    style E fill:#ffe4df,stroke:#b3412c,color:#702214
    style G fill:#dcfce7,stroke:#23804a,color:#14532d
```

**변경** · [AuthTokenService.reissue](../../server-api/src/main/java/io/github/kift/server/api/auth/service/AuthTokenService.java#L36)에만 격리 수준을 지정했다. 추가 실험 100회에서 동시 요청 500건 중 100건 성공, 400건 거부, 서버 오류 0건을 확인했다. [교착 상태와 클라이언트 처리 보기](06-concurrency.md)

## 7단계 다중 기기

같은 계정으로 두 번 로그인했다. 이번에는 서로 다른 A0과 B0을 제출한다. **서버 동작은 그대로 두고 테스트 범위를 넓혔다.**

```mermaid
flowchart TD
    A["한 회원 · 독립된 로그인 2개"] --> H["휴대폰 · A0"]
    A --> P["PC · B0"]
    H --> H1["동시 재발급 · 200<br/>A0 → A1"]
    P --> P1["동시 재발급 · 200<br/>B0 → B1"]
    H1 --> D[("PC가 B1로 로그아웃<br/>MySQL에 A1 해시만 남음")]
    P1 --> D
    D --> S["휴대폰 · A1로 재발급 성공<br/>기존 Access로도 조회 가능"]
    D --> F["PC · B1로 재발급 거부<br/>Access는 만료 전까지 유효"]
    style S fill:#dcfce7,stroke:#23804a,color:#14532d
    style F fill:#ffe4df,stroke:#b3412c,color:#702214
```

**검증** · [RefreshTokenStorageTest](../../server-api/src/test/java/io/github/kift/server/api/auth/RefreshTokenStorageTest.java)에서 동시 재발급 10회, 총 20건 모두 성공했다. 휴대폰이 먼저 로그아웃하는 경우도 확인했다. 서버가 두 로그인을 구분하는 기준은 각 Refresh의 해시다. [양쪽 로그아웃 결과 보기](07-multi-device.md)

[단계별 결과](README.md) · [전체 로드맵](plan.md)
