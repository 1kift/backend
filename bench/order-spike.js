// 선착순 주문 부하 테스트 (k6). 실행은 bench/run.sh가 Docker grafana/k6로 한다. 조건은 docs/order/benchmark-plan.md.
//
// 환경 변수
//   BASE_URL  서버 주소 (기본 http://host.docker.internal:8080)
//   USERS     몰리는 사용자 수 = VU 수. 사용자마다 다른 계정(bench{i}@kift.io)이다. (기본 500)
//   PATTERN   once  : N명이 같은 시각에 1번씩 누른다.
//             burst : N명이 최대 BURST_SECONDS 동안 누른다. 확정 응답(201, OUT_OF_STOCK, ALREADY_ORDERED)을 받으면 멈추고,
//                     그 밖의 응답(503, 5xx, 타임아웃 등)이면 50~150ms 쉬고 다시 누른다.
//   BURST_SECONDS  burst 최대 시간 (기본 10)
//   LABEL     결과 파일 이름 (results/<LABEL>.k6.json)
//
// 지표는 주문 요청만 따로 센다 (http_req_duration에는 setup의 로그인 요청도 섞이기 때문).

import http from 'k6/http';
import exec from 'k6/execution';
import { sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://host.docker.internal:8080';
const USERS = parseInt(__ENV.USERS || '500', 10);
const PATTERN = __ENV.PATTERN || 'once';
const BURST_SECONDS = parseInt(__ENV.BURST_SECONDS || '10', 10);
const LABEL = __ENV.LABEL || `local-u${USERS}-${PATTERN}`;
const PASSWORD = 'bench1234'; // BenchDataInitializer.PASSWORD
const START_DELAY_MS = 3000;  // setup이 끝난 뒤 모든 VU가 같은 시각에 출발하도록 기다리는 시간
const REQUEST_TIMEOUT = '30s';

if (PATTERN !== 'once' && PATTERN !== 'burst') {
    throw new Error(`PATTERN은 once 또는 burst: ${PATTERN}`);
}

// 확정 응답: 사용자가 결과를 알게 되는 응답. 이것을 받으면 더 누르지 않는다.
const FINAL_CODES = ['CREATED', 'OUT_OF_STOCK', 'ALREADY_ORDERED'];
// 응답 분류. 409/503은 body의 error.code로 나눈다.
const OUTCOMES = [
    'CREATED',               // 201 주문 성공
    'OUT_OF_STOCK',          // 409 품절
    'ALREADY_ORDERED',       // 409 이미 참여
    'EVENT_NOT_OPEN',        // 409 판매 기간 아님
    'ORDER_LOCK_TIMEOUT',    // 503 락 대기 시간 초과
    'ORDER_RETRY_EXHAUSTED', // 503 낙관적 락 재시도 소진
    'STOCK_NOT_LOADED',      // 503 Redis 재고 미적재
    'SERVER_ERROR',          // 그 밖의 5xx
    'TIMEOUT',               // 요청 타임아웃
    'NETWORK_ERROR',         // 연결 실패 등 (status 0)
    'OTHER',                 // 그 밖의 응답
];
const outcomeCounters = {};
for (const o of OUTCOMES) {
    outcomeCounters[o] = new Counter(`order_${o}`);
}

const orderReqs = new Counter('order_reqs');
const orderDuration = new Trend('order_duration', true);      // 주문 요청 하나의 응답 시간
const orderElapsed = new Trend('order_elapsed', true);        // 출발 시각부터 각 응답이 끝난 시각까지 (max = 주문 구간 전체 길이)
const userFinalTime = new Trend('user_final_time', true);     // 사용자가 확정 응답을 받기까지 걸린 시간
const userAttempts = new Trend('user_attempts');              // 사용자당 누른 횟수
const usersWithoutFinal = new Counter('users_without_final'); // 끝까지 확정 응답을 못 받은 사용자 수

export const options = {
    setupTimeout: '300s',
    summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max', 'count'],
    scenarios: {
        spike: {
            executor: 'per-vu-iterations',
            vus: USERS,
            iterations: 1,
            maxDuration: `${BURST_SECONDS + 90}s`,
        },
    },
};

export function setup() {
    const upcoming = http.get(`${BASE_URL}/api/v1/events/upcoming`);
    if (upcoming.status !== 200 || !upcoming.json('data.eventId')) {
        throw new Error(`이벤트 조회 실패: ${upcoming.status} ${upcoming.body}`);
    }
    const eventId = upcoming.json('data.eventId');

    // 로그인은 BCrypt 때문에 느리다. 50명씩 나눠서 병렬로 보낸다.
    const tokens = [];
    const BATCH = 50;
    for (let from = 1; from <= USERS; from += BATCH) {
        const reqs = [];
        for (let i = from; i < Math.min(from + BATCH, USERS + 1); i++) {
            reqs.push(['POST', `${BASE_URL}/api/v1/auth/login`,
                JSON.stringify({ email: `bench${i}@kift.io`, password: PASSWORD }),
                { headers: { 'Content-Type': 'application/json' }, tags: { name: 'login' } }]);
        }
        for (const res of http.batch(reqs)) {
            const token = res.status === 200 ? res.json('data.accessToken') : null;
            if (!token) {
                throw new Error(`로그인 실패: ${res.status} ${res.body}`);
            }
            tokens.push(token);
        }
    }

    return { eventId, tokens, startAt: Date.now() + START_DELAY_MS };
}

export default function (data) {
    const token = data.tokens[exec.vu.idInTest - 1];
    const params = {
        headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
        tags: { name: 'order' },
        timeout: REQUEST_TIMEOUT,
    };
    const body = JSON.stringify({ eventId: data.eventId });

    // 모든 사용자가 같은 시각에 출발한다 (오픈 순간 재현).
    const wait = data.startAt - Date.now();
    if (wait > 0) {
        sleep(wait / 1000);
    }

    const deadline = data.startAt + BURST_SECONDS * 1000;
    let attempts = 0;
    let finalReached = false;

    while (true) {
        const res = http.post(`${BASE_URL}/api/v1/orders`, body, params);
        attempts++;
        const outcome = classify(res);
        outcomeCounters[outcome].add(1);
        orderReqs.add(1);
        orderDuration.add(res.timings.duration);
        orderElapsed.add(Date.now() - data.startAt);

        if (FINAL_CODES.includes(outcome)) {
            finalReached = true;
            userFinalTime.add(Date.now() - data.startAt);
            break;
        }
        if (PATTERN === 'once' || Date.now() >= deadline) {
            break;
        }
        sleep(0.05 + Math.random() * 0.1);
    }

    userAttempts.add(attempts);
    if (!finalReached) {
        usersWithoutFinal.add(1);
    }
}

function classify(res) {
    if (res.status === 0) {
        // k6 오류 코드 1050 = 요청 타임아웃
        return res.error_code === 1050 ? 'TIMEOUT' : 'NETWORK_ERROR';
    }
    if (res.status === 201) {
        return 'CREATED';
    }
    let code = null;
    try {
        code = res.json('error.code');
    } catch (e) {
        code = null;
    }
    if (code && outcomeCounters[code]) {
        return code;
    }
    if (res.status >= 500) {
        return 'SERVER_ERROR';
    }
    return 'OTHER';
}

export function handleSummary(data) {
    const m = data.metrics;
    const count = (name) => (m[name] ? m[name].values.count : 0);
    const trend = (name) => (m[name] ? m[name].values : null);

    const outcomes = {};
    for (const o of OUTCOMES) {
        outcomes[o] = count(`order_${o}`);
    }
    const elapsed = trend('order_elapsed');
    const reqs = count('order_reqs');
    const spanSec = elapsed ? elapsed.max / 1000 : 0;

    const result = {
        label: LABEL,
        users: USERS,
        pattern: PATTERN,
        burstSeconds: PATTERN === 'burst' ? BURST_SECONDS : null,
        finishedAt: new Date().toISOString(),
        orderRequests: reqs,
        orderSpanMs: elapsed ? elapsed.max : null,
        throughputRps: spanSec > 0 ? reqs / spanSec : null,
        outcomes,
        usersWithoutFinal: count('users_without_final'),
        orderDurationMs: trend('order_duration'),
        userFinalTimeMs: trend('user_final_time'),
        userAttempts: trend('user_attempts'),
    };

    const d = result.orderDurationMs || {};
    const fmt = (v) => (v === undefined || v === null ? '-' : Math.round(v));
    const lines = [
        `[${LABEL}] users=${USERS} pattern=${PATTERN}`,
        `  orders: ${reqs} req in ${fmt(result.orderSpanMs)}ms (${result.throughputRps ? result.throughputRps.toFixed(1) : '-'} req/s)`,
        `  duration ms: p50=${fmt(d.med)} p95=${fmt(d['p(95)'])} p99=${fmt(d['p(99)'])} max=${fmt(d.max)}`,
        `  outcomes: ${OUTCOMES.filter((o) => outcomes[o] > 0).map((o) => `${o}=${outcomes[o]}`).join(' ')}`,
        `  users without final response: ${result.usersWithoutFinal}`,
        '',
    ];

    return {
        stdout: lines.join('\n'),
        [`results/${LABEL}.k6.json`]: JSON.stringify(result, null, 2),
    };
}
