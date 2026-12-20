# 주문 부하 테스트 (k6)

> **이 문서만 보고 부하 테스트를 처음부터 끝까지 진행할 수 있다.**
> 실행 → 결과 정리 → 결과 문서(`docs/order/99-benchmark.md`) 작성 → 상태 갱신까지 [전체 진행 순서](#1-전체-진행-순서)를 따른다.
> 배경(왜 5단계보다 부하 테스트가 먼저인가, 검토했던 대안)은 [docs/order/benchmark-plan.md](../docs/order/benchmark-plan.md)에 있다.

<br>

## 0. 목적

- 2~4단계 재고 방식 9개를 실제 HTTP 경로(`POST /api/v1/orders`)로 **사용자 500명, 1000명이 몰리는 상황**에서 측정한다.
- 단계마다 측정된 병목을 근거로 **"○○ 문제가 측정돼서 다음 단계로 갔다"**를 남긴다.
- 최종적으로 **1000명까지 병목 없이 안전하게 처리하는 방식**을 선택한다.
- 5단계(대기열, Kafka)는 **측정된 병목이 있을 때만** 도입을 검토한다.

<br>

## 1. 전체 진행 순서

| # | 할 일 | 참고 |
|:---:|---|---|
| 1 | 사전 준비를 확인한다 | [2절](#2-사전-준비) |
| 2 | 스모크 실행으로 스크립트가 도는지 본다 (약 2분) | [4절](#4-실행) |
| 3 | 전체 실행: 9개 방식 × 500/1000명 × `once`/`burst` × 2회 = **72회** (1~1.5시간 예상, 백그라운드로 돌린다) | [4절](#4-실행) |
| 4 | 모든 실행의 정확성(주문 = 재고)과 `k6ExitCode`를 확인한다. 실패한 조합은 그 조합만 다시 돌린다 | [5절](#5-결과-파일) |
| 5 | `node bench/summarize.js`로 2회차 표를 만들고, 목표치와 판단 기준으로 단계별 병목을 정한다 | [6절](#6-목표치), [7절](#7-병목-판단-기준) |
| 6 | 병목 원인이 애매하면 `samples.txt`, `app.log`를 보거나 해당 방식만 추가 실험한다 | [7절](#7-병목-판단-기준) |
| 7 | 수치를 보고 설정값(Hikari 커넥션 수, Tomcat 스레드, 락 대기 시간 등)을 바꿔 다시 측정한다. 실험할 때마다 실험 기록을 남긴다 | [10절](#10-설정-변경-실험) |
| 8 | `docs/order/99-benchmark.md`를 작성한다 | [8절](#8-결과-문서-작성-docsorder99-benchmarkmd) |
| 9 | 상태를 갱신한다 | [9절](#9-마무리-상태-갱신) |

<br>

## 2. 사전 준비

| 항목 | 확인 |
|---|---|
| Java 25 | PATH의 `java`가 25 미만이면 `~/.jdks`의 25를 쓴다. 다른 곳이면 `JAVA=.../bin/java` |
| Docker Desktop | 켜져 있어야 한다 (k6와 Redis가 컨테이너다) |
| MySQL 8.0 | `localhost:3306/kift`, root/root. 앱이 기동할 때마다 테이블을 새로 만든다 (`ddl-auto: create`) |
| Redis | `docker compose -f server-chat/compose.yaml up -d` (컨테이너 `kift-redis`, 호스트 포트 **16379**) |
| `mysql` CLI, `node` | PATH에 있어야 한다 |
| 8080 포트 | 비어 있어야 한다 (다른 서버를 끈다) |
| 셸 | Windows는 Git Bash |

> `run.sh`가 시작할 때 위 항목을 검사하고, 안 되어 있으면 이유를 출력하고 멈춘다.
>
> 결과 문서에 적을 **머신 사양**(CPU 모델·코어 수, 메모리, OS, Docker Desktop 메모리 할당)을 실행 전에 기록해 둔다.

<br>

## 3. 측정 조건

### 측정 대상: 9개

**주문 수와 재고가 맞지 않는 방식(0단계 no-lock, 트랜잭션 안 synchronized)은 측정하지 않는다.** 정확성이 깨지는 방식은 성능을 비교할 의미가 없다. 이 두 방식이 탈락한 근거는 `docs/order/00-no-lock.md`, `01-synchronized.md`의 동시성 테스트 결과를 인용한다.

| 단계 | 방식 | `run.sh` 이름 | 앱 프로퍼티 |
|:---:|---|---|---|
| 1 | Facade synchronized | `facade-synchronized` | entry=`synchronized`, stock-strategy=`no-lock` |
| 1 | Facade ReentrantLock | `reentrant-lock` | entry=`reentrant-lock`, stock-strategy=`no-lock` |
| 2 | 비관적 락 | `pessimistic` | entry=`service`, stock-strategy=`pessimistic` |
| 2 | 낙관적 락 + 재시도 | `optimistic-retry` | entry=`optimistic-retry`, stock-strategy=`optimistic` |
| 2 | 조건부 UPDATE | `conditional-update` | entry=`service`, stock-strategy=`conditional-update` |
| 3 | Lettuce 스핀 락 | `lettuce` | entry=`lettuce`, stock-strategy=`no-lock`, `redis-lock.enabled` |
| 3 | Redisson | `redisson` | entry=`redisson`, stock-strategy=`no-lock`, `redis-lock.enabled` |
| 4 | Redis DECR | `redis-decr` | entry=`redis-decr`, stock-strategy=`conditional-update`, `redis-stock.enabled` |
| 4 | Redis Lua | `redis-lua` | entry=`redis-lua`, stock-strategy=`conditional-update`, `redis-stock.enabled` |

> 1단계(JVM 락)는 서버 2대에서 깨지는 한계가 있지만, 부하 테스트는 서버 1대로 한다. 이 한계는 `docs/order/01-synchronized.md`의 결과를 인용한다.

### 시나리오

| 항목 | 설정 |
|---|---|
| 상황 | 오픈 순간 요청 폭주 |
| 재고 | 10개 |
| 사용자 수 | 500명, 1000명 (k6 VU = 사용자 수, 사용자마다 다른 계정. 토큰은 setup에서 미리 받는다) |
| `once` (동시 1회) | N명이 같은 시각에 1번씩 누른다 |
| `burst` (연타) | N명이 최대 10초 동안 누른다. 확정 응답(201, `OUT_OF_STOCK`, `ALREADY_ORDERED`)을 받으면 멈추고, 그 밖의 응답(503, 5xx, 타임아웃)이면 50~150ms 쉬고 다시 누른다 |
| 반복 | 조합마다 2회. 문서에는 **2회차** 값을 쓴다 (워밍업 영향 줄이기) |
| 서버 설정 | 기본값 (Tomcat 스레드 200, Hikari 커넥션 10, 락 대기 5초, 낙관적 재시도 50회) |
| 요청 타임아웃 | 30초 |

> 계정당 1회 주문 제한 때문에 성공한 사람이 다시 누르면 `ALREADY_ORDERED`(409)가 나온다. 그래서 409·503은 body의 `error.code`로 나눠 센다.
>
> bench 프로필은 주문 만료 스케줄러를 끈다. 결제 없는 주문이 1분 뒤 만료되어 재고가 돌아오면 정확성 확인이 흔들리기 때문이다.

<br>

## 4. 실행

```bash
# 스모크 (스크립트 동작만 확인, 결과는 문서에 쓰지 않는다)
METHODS="redis-lua" USER_COUNTS="20" PATTERNS="once burst" ROUNDS="1" bench/run.sh
rm -rf bench/results

# 전체 72회
bench/run.sh

# 일부만 (실패한 조합 재실행 등)
METHODS="pessimistic redis-lua" USER_COUNTS="1000" PATTERNS="burst" ROUNDS="1 2" bench/run.sh

# 결과 표 (기본 2회차, 1회차는 인자로)
node bench/summarize.js
node bench/summarize.js 1
```

| 환경 변수 | 기본값 | 설명 |
|---|---|---|
| `METHODS` | 9개 전부 | 3절 표의 `run.sh` 이름, 공백으로 구분 |
| `USER_COUNTS` | `500 1000` | 몰리는 사용자 수 (= k6 VU 수, 앱이 이 수만큼 계정을 만든다) |
| `PATTERNS` | `once burst` | |
| `ROUNDS` | `1 2` | 회차 |
| `SKIP_BUILD` | `0` | `1`이면 jar를 다시 빌드하지 않는다 |
| `EXTRA_ARGS` | 없음 | 설정 변경 실험용 앱 프로퍼티 (예: `--spring.datasource.maximum-pool-size=30`). [10절](#10-설정-변경-실험) |
| `JAVA_OPTS` | 없음 | 설정 변경 실험용 JVM 옵션 (예: `-Xmx2g`) |
| `TAG` | 없음 | `EXTRA_ARGS`나 `JAVA_OPTS`를 쓰면 **필수**. 결과 이름 뒤에 붙는다 (예: `redis-lua-u1000-burst-r2-pool30`). 기본 설정 결과를 덮어쓰지 않게 한다 |

- 실행 중 다른 무거운 작업을 하지 않는다 (앱, DB, Redis, k6가 한 머신에서 돈다).
- 같은 label로 다시 실행하면 결과 파일을 덮어쓴다.

<br>

## 5. 결과 파일

`bench/results/`(git에 올리지 않는다)에 실행 하나마다 4개가 생긴다. `<label>` = `<방식>-u<사용자 수>-<패턴>-r<회차>` (예: `redis-lua-u1000-burst-r2`)

| 파일 | 내용 |
|---|---|
| `<label>.k6.json` | 요청 수, 처리량, 응답 시간 분포(`orderDurationMs`), 확정 응답까지 시간(`userFinalTimeMs`), 응답 종류별 수(`outcomes`), 사용자당 시도 횟수, 확정 응답을 못 받은 사용자 수 |
| `<label>.server.json` | 정확성(`correctness`: 주문 수, DB/Redis 남은 재고), 서버 지표 최댓값(`serverMax`), `k6ExitCode`, 앱 ERROR 로그 줄 수 |
| `<label>.samples.txt` | 0.5초 간격 서버 지표 원본: Hikari active/pending, Tomcat busy 스레드, 프로세스 CPU |
| `<label>.app.log` | 앱 로그 |

**실행 뒤 확인**: 모든 `server.json`에서 `orders = totalStock`, `dbRemainingStock = 0`, Redis 방식은 `redisRemainingStock = 0`, `k6ExitCode = 0`이어야 한다. 아니면 `app.log`로 원인을 보고 그 조합만 다시 돌린다. 정확성이 깨졌다면 측정 문제가 아니라 **버그**이므로 결과 문서에 쓰기 전에 사용자에게 알린다.

### 지표 읽는 법

| 지표 | 보는 이유 |
|---|---|
| req/s | 주문 요청 수 ÷ 주문 구간 길이. 같은 시간에 몇 건을 처리하는가 |
| p50 / p95 / p99 / max | 주문 요청 하나의 응답 시간 (로그인 제외). 대부분의 요청과 느린 꼬리 |
| 확정까지 p95 | 사용자가 결과(성공/품절)를 알기까지 걸린 시간. `burst`는 재시도 포함 |
| 201 / 품절 / 이미 참여 / 503 / 5xx·타임아웃 | 응답 분포. 503은 락 타임아웃, 재시도 소진, 재고 미적재 |
| 미확정 사용자 | 끝까지 결과를 모르고 떠난 사용자 수 |
| Hikari 대기 max | DB 커넥션을 기다린 스레드 수 (풀 10개). 계속 쌓이면 DB 커넥션이 병목 |
| Tomcat busy max | 요청 처리 중인 스레드 수 (최대 200). 200에 붙으면 API 서버 입구가 포화 |
| CPU max | 앱 프로세스 CPU. 100%에 가까우면 앱 CPU가 병목 |

<br>

## 6. 목표치

"병목 없이 안전하게 처리"의 정의다. **측정 전에 고정하고, 결과를 본 뒤 바꾸지 않는다.**

| 기준 | 값 |
|---|---|
| 정확성 | 주문 수 = 10, DB 남은 재고 = 0 (Redis 방식은 Redis 남은 재고도 0) |
| 실패 | 503 0건, 5xx 0건, 타임아웃 0건, 확정 응답을 못 받은 사용자 0명 |
| 응답 시간 | 주문 요청 p95 < 500ms, p99 < 1s |
| 자원 | Hikari `pending`이 계속 쌓이지 않는다 (`samples.txt`로 확인) |

`summarize.js`의 "목표" 열이 정확성, 실패, 응답 시간을 자동 판정한다 (✅ 또는 ❌ + 걸린 이유). Hikari 대기는 `samples.txt`를 보고 직접 판단한다.

**최종 선택 기준**: 1000명 `once`와 `burst` 모두에서 목표치를 만족하는 방식 중, 응답 시간과 서버 자원 여유가 가장 좋은 방식을 고른다. 차이가 작으면 운영 복잡도(Redis 의존, 보상 로직, 서버 여러 대 대응)가 낮은 쪽을 고른다. 1000명을 만족하는 방식이 없으면 그 사실과 병목을 그대로 쓰고 5단계 검토로 넘긴다.

<br>

## 7. 병목 판단 기준

단계마다 아래 표에 대입해 병목을 정하고, 그 병목이 다음 단계에서 해소되는지 수치로 확인한다.

| 관찰 | 의미 | 다음 조치 |
|---|---|---|
| 목표치를 만족한다. 5xx와 커넥션 대기가 없다. | 병목 없음 | 아무것도 넣지 않는다. "도입하지 않은 이유"를 남긴다. |
| 락 대기로 응답 시간이 사용자 수에 비례해 늘거나 503(락 타임아웃)이 난다. | 직렬화(락)가 병목 | 락 범위를 줄이는 다음 단계(DB 조건부 UPDATE → Redis 원자 연산)와 비교한다. |
| 503(재시도 소진)이 나거나 재시도로 요청이 늘어난다. | 낙관적 락 충돌이 병목 | 충돌이 없는 방식(조건부 UPDATE, Redis 원자 연산)과 비교한다. |
| 커넥션 대기가 크다. 원인이 JWT 필터의 요청당 사용자 조회다. | 인증 경로가 병목 | 사용자 조회 캐싱이 먼저다. 대기열보다 훨씬 싸다. |
| 커넥션 대기가 크다. 원인이 재고 차감 쿼리다. | DB가 병목 | DB 앞에서 거르는 Redis 재고(4단계)와 비교한다. |
| API 서버가 포화된다 (Tomcat busy 200, CPU 포화, 응답 시간 급증, 5xx, 타임아웃). DB와 Redis는 여유가 있다. | 입구 트래픽이 병목 | 입장 대기열(Redis ZSET)을 검토한다. |
| 성공 경로(DB 트랜잭션)가 느려서 응답을 DB와 떼어 놓아야 한다. | DB 쓰기 지연이 병목 | Kafka 비동기 저장을 검토한다 (재고 1~10에서는 가능성이 낮다). |

- **서술은 측정값을 따른다.** 어떤 단계가 1000명을 문제없이 처리하면 "여기서도 충분했다"고 그대로 쓴다. 다음 단계로 간 이유는 그 단계에서 **실제로 나온 수치**로만 쓴다. 측정에서 문제가 없었는데 다음 단계로 간 이유가 기능적인 것(예: 1단계는 서버 2대에서 깨진다)이면 그 근거 문서를 인용하고 "부하 때문이 아님"을 밝힌다.
- 원인이 애매하면(예: Hikari 대기가 인증 조회 때문인지 재고 쿼리 때문인지) 실행 중 스레드 덤프(`jcmd <pid> Thread.print`)를 보거나 설정을 바꿔 실험한다 ([10절](#10-설정-변경-실험)).
- **병목이 설정값 때문인지 방식 자체 때문인지 구분한다.** 예: 비관적 락이 Hikari 대기로 느렸는데 풀을 늘려도 그대로면 방식(row 락 직렬화)의 한계이고, 풀을 늘려 해소되면 설정 문제다. "다음 단계로 간 이유"는 **설정으로 해소되지 않는 병목**이어야 한다.

<br>

## 8. 결과 문서 작성 (`docs/order/99-benchmark.md`)

같은 폴더의 다른 문서(`docs/order/0*.md`)와 같은 형식을 따른다: 맨 위 "한 줄 요약" 인용 블록, 구분 표, `<br>`로 절 구분, 표 위주.

1. **요약**
   - 최종 선택 방식과 한 줄 근거 (예: "○○는 1000명 연타에서도 p99 ○ms, 503 0건으로 목표를 만족했다")
   - 5단계(대기열/Kafka) 도입 여부와 한 줄 근거
2. **환경과 조건**: 머신 사양, 3절 조건, 6절 목표치, 실행 명령, 측정 일자
3. **단계별 결과** (1 → 2 → 3 → 4단계 순서). 단계마다:
   - `summarize.js` 출력에서 그 단계 방식들의 행을 500명/1000명 × `once`/`burst` 표로 옮긴다
   - **관찰된 병목**: 어떤 수치가 목표를 벗어났고, 서버 지표(Hikari 대기, Tomcat busy, CPU)와 `samples.txt`로 본 원인
   - **그래서 다음 단계로 갔다**: "○단계는 1000명 연타에서 p99 ○ms, 503 ○건이 나왔다. 원인은 ○○다. 이를 줄이려고 ○단계로 갔다." 형식. 4단계는 "최종 선택" 또는 "5단계가 필요한 이유"로 끝난다
   - 그 단계에서 설정 변경 실험을 했다면 **결과 요약과 결론**(설정으로 해소됐는가)을 여기에 쓰고, 상세는 "설정 변경 실험" 절로 연결한다
4. **전체 비교 표**: 9개 방식을 한 표에 (1000명 `burst` 기준 + 필요하면 다른 조합). 기본 설정 결과다
5. **설정 변경 실험**: [10절](#10-설정-변경-실험)의 실험 기록(`bench/experiments.md`)을 정리해 옮긴다. 실험마다 가설 → 바꾼 설정(기본값 → 변경값) → 전후 비교 표 → 결론. 효과가 없거나 나빠진 실험도 빼지 않는다
6. **최종 선택**: 6절 최종 선택 기준을 적용한 결과와 이유. 목표치를 만족한 다른 방식을 고르지 않은 이유도 쓴다. 최종 방식이 기본 설정이 아닌 **바꾼 설정에서** 목표를 만족했다면 그 설정값과 근거를 함께 쓴다
7. **권장 설정**: 최종 방식에 쓸 설정값과 기본값 대비 바꾼 이유. 바꿀 것이 없으면 "기본값으로 충분했다"와 근거
8. **5단계 결정**: 7절 표에 대입한 결과. 도입하지 않으면 "측정해서 필요 없음을 확인했다"를 근거로 남긴다
9. **한계**: 한 머신(절대 수치 아님), 서버 1대, 재고 10, 1회차 대비 2회차 차이가 컸던 조합
10. **원본**: 1회차 표(`node bench/summarize.js 1`)를 `<details>`로 접어서 붙인다

<br>

## 9. 마무리 (상태 갱신)

| 파일 | 바꿀 내용 |
|---|---|
| `docs/order/benchmark-plan.md` | 상단 상태를 "✅ 실행 완료"로, 9절 체크리스트 체크 |
| `docs/order/README.md` | 단계 표의 "부하 테스트" 행: 문서에 `99-benchmark.md` 링크, 결과에 최종 선택 한 줄. 5단계 행도 결정에 맞게 갱신 |
| `docs/order/plan.md` | "부하 테스트" 행 상태 갱신, 5단계 결정 기록 |

- 실험으로 찾은 권장 설정을 실제 `application.yaml`(기본, 운영 `application-prod.yaml`)에 반영하는 것은 **코드 변경이므로 결과 문서에 권장으로만 쓰고, 반영 여부는 사용자에게 묻는다.** `application-bench.yaml`도 바꾸지 않는다 (설정 변경은 `EXTRA_ARGS`로만 한다. 그래야 기본 설정 결과와 비교가 유지된다).
- 커밋은 사용자가 직접 한다.

<br>

## 10. 설정 변경 실험

수치를 보고 설정값을 바꿔 다시 측정해도 된다. 단, **모든 실험을 기록으로 남긴다.**

### 규칙

| 규칙 | 이유 |
|---|---|
| **기본 설정으로 9개 방식 전체를 먼저 측정한다** | 방식끼리 비교하는 기준선이다. 설정 변경 결과는 이 기준선과 비교한다 |
| 설정은 `EXTRA_ARGS`/`JAVA_OPTS` + `TAG`로만 바꾼다. 소스나 yaml을 고치지 않는다 | 기본 설정 결과를 덮어쓰지 않고, 어떤 값으로 돌렸는지가 `server.json`(`extraArgs`, `javaOpts`)에 남는다 |
| 한 실험에서는 **설정 하나만** 바꾼다 (같이 바꿔야 의미가 있는 경우만 묶고, 이유를 쓴다) | 무엇 때문에 달라졌는지 알 수 있게 |
| 가설을 먼저 쓰고 돌린다 | "Hikari 대기가 크니 풀을 늘리면 p99가 줄 것이다"처럼. 결과가 가설과 다르면 그것도 기록한다 |
| 실험도 2회 돌리고 2회차 값을 쓴다 | 기본 측정과 같은 조건 |
| 목표치(6절)는 바꾸지 않는다 | 설정을 바꿔서 목표에 맞추는 것이지, 목표를 낮추는 것이 아니다 |
| 효과가 없거나 나빠진 실험도 기록한다 | "늘려도 소용없었다"가 방식의 한계를 보여 주는 근거다 |

```bash
# 예: 비관적 락이 Hikari 대기로 느렸다 → 풀 30으로
EXTRA_ARGS="--spring.datasource.maximum-pool-size=30" TAG=pool30 \
  METHODS="pessimistic" USER_COUNTS="1000" PATTERNS="once burst" bench/run.sh
node bench/summarize.js 2 pool30
```

### 바꿔 볼 수 있는 설정

| 설정 | 기본값 | 바꿔 볼 때 | 주의 |
|---|---|---|---|
| `--spring.datasource.maximum-pool-size` | 10 | Hikari 대기(`pending`)가 계속 쌓일 때 | MySQL `max_connections`가 151이다 (현재 PC 기준). 이보다 크게 하지 않는다. 풀을 늘려도 같은 row 락을 기다리면 효과가 없다 |
| `--spring.datasource.connection-timeout` | 30000 (ms) | 커넥션을 못 얻어 실패할 때 | 늘리면 실패 대신 대기가 길어진다 |
| `--server.tomcat.threads.max` | 200 | Tomcat busy가 최대에 붙고 CPU에 여유가 있을 때 | 스레드를 늘려도 뒤의 락/커넥션에서 기다리면 대기만 늘어난다 |
| `--server.tomcat.accept-count` | 100 | 스레드가 모두 바쁠 때 연결 거절·타임아웃이 날 때 | |
| `--server.tomcat.max-connections` | 8192 | 1000명 동시 연결에서 연결 오류가 날 때 | |
| `--kift.order.lock-wait-timeout` | 5s | 락 방식(1·3단계)에서 503(`ORDER_LOCK_TIMEOUT`)이 날 때 | 늘리면 503 대신 응답 시간이 길어진다. 목표(p99 < 1s)와 같이 본다 |
| `--kift.order.lock-spin-interval` | 20ms | Lettuce 스핀 락에서 Redis 요청이 많거나 대기가 길 때 | 줄이면 Redis 부하 증가, 늘리면 대기 증가 |
| `--kift.order.lock-lease-time` | 5s | Lettuce 락이 처리 중 만료될 때 | |
| `--kift.order.optimistic-max-attempts` | 50 | 낙관적 락에서 503(`ORDER_RETRY_EXHAUSTED`)이 날 때 | 늘리면 DB 요청이 늘어난다 |
| `--kift.order.optimistic-retry-backoff` | 10ms | 낙관적 락 충돌이 많을 때 | |
| `JAVA_OPTS="-Xmx..."` | JVM 기본 | GC가 잦거나 메모리가 부족할 때 (`app.log`) | |

> 위 표에 없는 설정도 바꿔도 된다. 바꿀 때 이 표에 행을 추가한다.
>
> 설정 이름은 `application.yaml`과 각 Facade의 `@Value`에서 확인할 수 있다. Hikari 설정은 `spring.datasource.hikari.*`가 아니라 **`spring.datasource.*`** 아래에 바로 쓴다 (`JpaConfig`가 `spring.datasource`를 HikariDataSource에 직접 바인딩한다).

### 실험 기록 (`bench/experiments.md`)

실험할 때마다 `bench/experiments.md`에 아래 형식으로 추가한다 (git에 올린다). 결과 문서를 쓸 때 이 기록을 정리해 옮긴다.

```markdown
## E1. 비관적 락 Hikari 풀 10 → 30 (TAG: pool30)

- 일시: 2027-01-05
- 계기: 기본 설정 1000명 burst에서 p99 ○ms, Hikari 대기 max ○ (samples.txt에서 ○초 동안 계속 쌓임)
- 가설: 커넥션 대기가 병목이면 풀을 늘리면 p99가 줄어든다
- 바꾼 설정: `--spring.datasource.maximum-pool-size=30` (기본 10)
- 대상: pessimistic, 1000명, once/burst, 2회
- 결과 (2회차):

| 조건 | 설정 | p95 | p99 | 503 | Hikari 대기 max | Tomcat busy max | CPU max | 목표 |
|---|---|---|---|---|---|---|---|---|
| 1000명 burst | 기본 (풀 10) | | | | | | | |
| 1000명 burst | 풀 30 | | | | | | | |

- 결론: (가설이 맞았나, 설정으로 해소되는 병목인가 방식의 한계인가, 다음에 할 일)
```
