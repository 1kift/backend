# 6단계 · 같은 Refresh Token으로 동시에 재발급하면?

> **한 줄 요약**
>
> 같은 Refresh A로 동시에 다섯 번 요청했을 때 한 건만 새 토큰 쌍을 받았다. 나머지 네 건은 `401 INVALID_REFRESH_TOKEN`으로 거부됐다.

| 구분 | 내용 |
|---|---|
| 상황 | 내 정보 등 다섯 API가 같은 Access Token으로 요청을 보내고 모두 `401 TOKEN_EXPIRED`를 받았다. |
| 서버 변경 | MySQL 교착 상태를 재현하고 재발급 트랜잭션에만 `READ_COMMITTED`를 적용했다. |
| 클라이언트 목표 | 재발급을 한 번만 요청하고, 늦게 온 A의 실패 응답이 새 토큰을 지우지 않게 한다. |
| 유지 | [5단계](05-rotation.md)의 API 형식과 최초 Refresh 만료 시각 |

<br>

## 1. 다섯 요청이 각각 재발급을 시도하면?

5단계에서는 A를 한 번 쓴 **뒤에** 다시 보냈다. 이번에는 다섯 요청이 모두 A의 서명과 만료 검사를 마친 상태에서 교체를 시도한다.

```mermaid
flowchart TD
    A["보호 API 5건에서 Access 만료"] --> B["Refresh A로 각자 재발급<br/>POST /api/v1/auth/reissue"]
    B --> C{"MySQL에서 유효한 A를<br/>몇 건 삭제했나?"}
    C -->|"1건 삭제한 요청 1개"| D["B 해시 저장 후 커밋"]
    C -->|"0건 삭제한 요청 4개"| E["401 INVALID_REFRESH_TOKEN<br/>토큰 없음"]
    D --> F["200 OK · 새 Access와 Refresh B 저장"]
    F --> G["이후 A의 401이 도착하면?"]
    E -.-> G
    G --> H["무조건 로그아웃하면<br/>방금 받은 B도 잃는다"]
    style F fill:#dcfce7,stroke:#23804a,color:#14532d
    style H fill:#ffe4df,stroke:#b3412c,color:#702214
```

성공 응답이 먼저 도착한다는 보장은 없다. 위 그림은 성공 후에 실패 응답이 도착하는 경우를 보여 준다.

<br>

## 2. 왜 처음에는 401 대신 500이 나왔을까?

[5단계의 조건부 삭제](05-rotation.md)는 A를 한 건 삭제한 요청만 B를 발급하게 한다. 그런데 첫 실험에서 **10회 중 6회**는 중복 요청에 `500 INTERNAL_ERROR`가 섞였다. 일부 요청은 삭제 건수를 돌려받기 전에 MySQL이 트랜잭션을 중단했다.

임시 MySQL의 `SHOW ENGINE INNODB STATUS`에서 같은 `token_hash` 인덱스에 대한 두 작업을 확인했다. 한 요청이 A를 삭제하고 새 B를 넣는 동안 다른 요청도 A를 삭제하려 했다.

```mermaid
flowchart TD
    subgraph before["변경 전 · REPEATABLE READ"]
        X["요청 1 · A 삭제 후 B 삽입 시도"]
        Y["요청 2 · 같은 A 삭제 시도"]
        X -->|"B를 넣을 인덱스 구간에서 대기"| Y
        Y -->|"A의 잠금 해제를 기다림"| X
        Y --> Z["교착 상태 · MySQL 오류 1213<br/>요청 2 롤백 → 500"]
    end
    subgraph after["변경 후 · READ COMMITTED"]
        P["요청 1 · A 삭제<br/>B 삽입 후 커밋"]
        Q["요청 2 · A 삭제 결과 0건"]
        P --> Q --> R["401 INVALID_REFRESH_TOKEN"]
    end
    Z ~~~ P
    style Z fill:#ffe4df,stroke:#b3412c,color:#702214
    style R fill:#dcfce7,stroke:#23804a,color:#14532d
```

재발급 메서드에만 `@Transactional(isolation = Isolation.READ_COMMITTED)`를 지정했다. 이 수준에서는 일반적인 `DELETE`가 인덱스 레코드 사이의 빈 구간까지 잠그지 않는다. 고유 키 중복 검사와 외래 키 검사는 예외다. 자세한 동작은 [MySQL 8.0의 트랜잭션 격리 수준](https://dev.mysql.com/doc/refman/8.0/en/innodb-transaction-isolation-levels.html)에서 확인할 수 있다.

| 선택지 | 판단 |
|---|---|
| 잠금 오류를 모두 401로 응답 | 실제 DB 장애도 토큰 오류로 처리해 정상 사용자를 로그아웃시킬 수 있다. |
| 재발급의 잠금 범위 조정 | A의 해시, 회원 ID, 만료 조건으로 삭제한 건수가 1일 때만 교체한다. A 삭제와 B 저장은 계속 한 트랜잭션으로 처리한다. |

<br>

## 3. 클라이언트에서 재발급 한 번을 공유하기

같은 로그인에서 진행 중인 재발급 작업(`Promise`)을 공유한다. 다음은 한 탭 안에서 다섯 조회가 겹친 경우의 권장 흐름이다.

```mermaid
sequenceDiagram
    participant R as 조회 요청 5개
    participant C as 클라이언트 인증 처리
    participant S as API 서버
    R->>C: 첫 번째 401 TOKEN_EXPIRED
    C->>S: Refresh A로 재발급 1회
    R->>C: 나머지 네 요청도 만료
    Note over R,C: 같은 재발급 결과를 기다린다
    S-->>C: 200 · 새 Access와 Refresh B
    C->>C: 같은 로그인과 A인지 확인
    C->>C: 두 토큰을 함께 저장
    C-->>R: 새 Access 공유
    R->>S: 각 조회를 한 번씩 재시도
    S-->>R: 조회 결과
```

요청을 보낼 때 로그인 세션과 당시 토큰을 기억한다. 응답이 돌아오면 저장된 값과 비교해 아래처럼 처리한다.

| 응답이 도착한 상황 | 클라이언트 동작 |
|---|---|
| 보호 API가 `401 TOKEN_EXPIRED`를 반환 | 같은 로그인에서 이미 Access가 교체됐으면 최신 값으로 한 번 재시도한다. 그대로라면 재발급 작업을 만들거나 진행 중인 작업을 기다린다. |
| A로 보낸 재발급이 성공 | 여전히 같은 로그인과 A일 때만 새 Access와 B를 함께 저장한다. |
| A의 성공 후 뒤늦게 A의 `401 INVALID_REFRESH_TOKEN`이 도착 | 현재 값은 B이므로 무시한다. B를 지우거나 로그인 화면으로 보내지 않는다. |
| 공유한 재발급이 `401 INVALID_REFRESH_TOKEN`으로 끝남 | 같은 로그인과 A가 그대로이고 다른 재발급이 진행 중이지 않을 때만 다시 로그인하도록 안내한다. |
| 대기 중 로그아웃하거나 다시 로그인 | 이전 로그인의 성공과 실패를 모두 무시한다. 새 로그인으로 이전 요청을 재시도하지 않는다. |
| 통신 오류나 서버 오류, 재시도한 조회가 다시 실패 | 오류를 호출 화면에 전달하고 자동 반복을 멈춘다. |

재발급 작업이 끝나면 성공 여부와 관계없이 해당 작업의 공유 참조만 비운다. 재발급 API 자체에는 재시도 처리를 적용하지 않는다. 위 표는 클라이언트 구현을 위한 예시다. 한 탭에서 공유하는 작업만으로는 다른 탭의 요청까지 합칠 수 없다.

<br>

## 4. MySQL 검증 결과

2026-12-16에 Testcontainers로 띄운 MySQL 8.0.46과 MockMvc로 검증했다. 매회 새로 로그인하고, 다섯 스레드가 모두 실제 JWT 검증을 마칠 때까지 `CountDownLatch`로 기다린 뒤 각 트랜잭션에서 교체를 진행했다. 첫 실험과 같은 조건에서 재발급의 격리 수준만 변경했다.

| 변경 후 실험 | 동시 재발급 요청 | 200 | 401 | 500 | 매회 교체 직후 MySQL |
|---|---:|---:|---:|---:|---|
| 기본 10회 | 50건 | 10건 | 40건 | 0건 | B의 해시 1건 |
| 추가 100회 | 500건 | 100건 | 400건 | 0건 | B의 해시 1건 |

거부 응답에는 모두 `error.code`가 `INVALID_REFRESH_TOKEN`으로 표시됐고 `data`는 없었다. 아래 후속 요청은 위 집계에서 제외했다.

| 매회 확인한 후속 동작 | 결과 |
|---|---|
| A를 다시 제출 | `401 INVALID_REFRESH_TOKEN` |
| 성공한 응답의 Access로 `GET /api/v1/users/me` | `200 OK`와 로그인한 회원의 이메일 |
| 성공한 응답의 B로 재발급 | `200 OK`와 새 토큰 쌍을 받음. DB에는 C의 해시만 남음 |
| 교체된 B를 다시 제출 | `401 INVALID_REFRESH_TOKEN` |

최종 실행에서 [기본 인증 테스트](README.md#기본-인증-테스트) 58건과 MySQL 통합 테스트 20건을 포함해 JWT, API 인증, 채팅 연결 인증 테스트 **128건이 모두 통과했다.**

MySQL 통합 테스트만 다시 실행하려면 Docker가 실행 중인 상태에서 저장소 루트에서 아래 명령을 사용한다. 동시 재발급은 10회 반복한다. 추가 실험에서는 `@RepeatedTest` 횟수만 100으로 올렸다.

```sh
sh ./gradlew :server-api:test \
  --tests 'io.github.kift.server.api.auth.RefreshTokenStorageTest' \
  --rerun-tasks --console=plain
```

<br>

## 5. 한계와 다음 단계

이번 실험은 같은 A를 제출한 요청이 겹치는 상황을 검증했다. 모든 종류의 교착 상태를 방지하거나 커밋 뒤 유실된 성공 응답을 복구하지는 않는다. 클라이언트 흐름은 이 백엔드 저장소에서 문서로만 제시했다.

[7단계](07-multi-device.md)에서는 같은 회원이 **휴대폰과 PC에서 각각 로그인**한다. 한쪽에서 교체하거나 로그아웃할 때 다른 기기에 남는 토큰을 확인한다.

| 파일 | 먼저 볼 부분 |
|---|---|
| [AuthTokenService.java](../../server-api/src/main/java/io/github/kift/server/api/auth/service/AuthTokenService.java) | `reissue`의 격리 수준과 교체 트랜잭션 |
| [RefreshTokenRepository.java](../../domain/src/main/java/io/github/kift/domain/auth/repository/RefreshTokenRepository.java) | `deleteActive`가 검사하는 해시, 회원 ID, 만료 시각 |
| [RefreshTokenStorageTest.java](../../server-api/src/test/java/io/github/kift/server/api/auth/RefreshTokenStorageTest.java) | `reissueConcurrently`와 성공 응답의 두 토큰 검증 |

[이전 단계](05-rotation.md) · [단계별 결과](README.md) · [7단계 다중 기기 로그인](07-multi-device.md)
