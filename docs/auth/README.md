# Refresh Token으로 로그인 유지하기

오후 2시에 로그인한 회원이 2시 11분에 다시 **내 정보**를 연다. Access Token은 이미 만료됐다. 2단계부터는 클라이언트가 유효한 Refresh Token으로 새 Access Token을 받아 같은 요청을 다시 보낼 수 있다.

**[0~7단계 변경 전후를 그림으로 비교하기](changes.md)** · [전체 로드맵](plan.md) · [인증 테스트 138건 실행 방법](07-multi-device.md#테스트-실행)

> **현재 API 사용법** · 재발급 응답의 `data.accessToken`과 `data.refreshToken`을 함께 갱신한다. 다음 재발급과 로그아웃에는 해당 로그인에서 가장 최근에 받은 Refresh Token을 보낸다.
> 여러 조회가 동시에 만료되면 [한 번의 재발급 결과를 공유](06-concurrency.md#3-클라이언트에서-재발급-한-번을-공유하기)한다.

## 단계별 결과

| 단계 | 로그인으로 받은 토큰 | Access Token 만료 후 내 정보 조회 | 검증 결과 |
|:---:|---|---|---|
| [0](00-access-only.md) | Access Token | `401 TOKEN_EXPIRED` → 재로그인 필요 | ✅ 기존 테스트 43건 통과 |
| [1](01-refresh-issue.md) | Access 10분 + Refresh 60분 | Refresh가 유효해도 아직 재발급 API가 없어 재로그인 필요 | ✅ 로그인 검증을 확대한 테스트 43건 통과 |
| [2](02-reissue.md) | Access 10분 + Refresh 60분 | `POST /api/v1/auth/reissue` → 새 Access로 재시도 → `200 OK` | ✅ 기본 인증 테스트 51건 통과 |
| [3](03-refresh-storage.md) | Access 10분 + Refresh 60분 | MySQL에 유효한 기록이 남은 Refresh로만 재발급 가능 | ✅ 기본 인증 54건, MySQL 통합 4건 통과 |
| [4](04-logout.md) | Access 10분 + Refresh 60분 | 로그아웃한 Refresh는 재발급 거부, 다른 로그인은 유지 | ✅ 기본 인증 58건, MySQL 통합 6건 통과 |
| [5](05-rotation.md) | Access 10분 + Refresh 최초 만료 시각 유지 | 재발급마다 두 토큰을 교체하고 이전 Refresh 재사용 거부 | ✅ 기본 인증 58건, MySQL 통합 10건 통과 |
| [6](06-concurrency.md) | Access 10분 + Refresh 최초 만료 시각 유지 | 같은 Refresh로 동시 재발급 5건 중 1건 성공, 4건 거부 | ✅ 기본 인증 58건, MySQL 통합 20건 통과 |
| [7](07-multi-device.md) | 로그인마다 별도의 Access와 Refresh | 휴대폰과 PC가 각각 재발급할 수 있고 한쪽만 로그아웃 가능 | ✅ 기본 인증 58건, MySQL 통합 30건 통과 |

<br>

## 같은 요청이 어떻게 달라질까?

내 정보 조회가 만료로 실패한 뒤의 흐름을 비교한다. 2단계부터 클라이언트는 재로그인 전에 재발급을 시도할 수 있다.

```mermaid
flowchart TD
    A["GET /api/v1/users/me"] --> B["401 TOKEN_EXPIRED"]
    B -->|이전 · 1단계| C["다시 로그인"]
    B -->|2단계부터| D{"Refresh가 유효하고<br/>활성 회원인가?"}
    D -->|예| T{"3단계 · MySQL에<br/>유효한 기록이 있나?"}
    T -->|예| E["5단계 · 사용한 Refresh 회수<br/>새 Access와 Refresh 발급"]
    T -->|아니요| F
    D -->|아니요| F["다시 로그인"]
    E --> G["두 토큰 갱신 후<br/>새 Access로 내 정보 조회"]
    G --> H["200 OK · 내 정보 표시"]
    style C fill:#ffe4df,stroke:#b3412c,color:#702214
    style F fill:#ffe4df,stroke:#b3412c,color:#702214
    style H fill:#dcfce7,stroke:#23804a,color:#14532d
```

| 토큰 | 어디에 쓰나? | 현재 로그아웃 동작 |
|---|---|---|
| Access Token | 보호 API 요청의 `Authorization: Bearer <토큰>` 헤더 | 만료 전까지 유효하므로 클라이언트에서 삭제한다. |
| Refresh Token | 재발급과 로그아웃 요청의 JSON 본문 `refreshToken` 필드 | 서버가 제출한 값의 해시만 삭제한다. 교체 전 값을 보내면 최신 토큰은 남는다. |

<br>

## 기본 인증 테스트

저장소 루트에서 실행한다. 아래 세 테스트는 실제 DB나 서버를 따로 띄우지 않아도 된다.

```sh
sh ./gradlew :common-jwt:test --tests 'io.github.kift.common.jwt.JWTUtilTest' \
  :server-api:test --tests 'io.github.kift.server.api.auth.filter.JWTVerificationFilterTest' \
  --tests 'io.github.kift.server.api.config.SecurityConfigTest' --rerun-tasks --console=plain
```

| 테스트 | 확인하는 동작 |
|---|---|
| [JWTUtilTest](../../common-jwt/src/test/java/io/github/kift/common/jwt/JWTUtilTest.java) | 토큰 생성, 서명과 만료 검증, Access와 Refresh 타입 구분 |
| [JWTVerificationFilterTest](../../server-api/src/test/java/io/github/kift/server/api/auth/filter/JWTVerificationFilterTest.java) | 인증 정보 설정, 검증 실패 사유 기록, 다음 필터로 요청 전달 |
| [SecurityConfigTest](../../server-api/src/test/java/io/github/kift/server/api/config/SecurityConfigTest.java) | MockMvc로 보안 필터 체인을 통과한 로그인, 재발급, 로그아웃, 보호 API와 공개 API의 응답 |

MySQL 통합 테스트는 [저장과 회수](03-refresh-storage.md#4-검증-결과), [같은 Refresh의 동시 재발급](06-concurrency.md#4-mysql-검증-결과), [두 로그인 간의 독립성](07-multi-device.md#4-두-기기에서-확인한-결과)을 검증한다.
