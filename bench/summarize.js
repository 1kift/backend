// bench/results의 결과(<label>.k6.json + <label>.server.json)를 문서에 붙일 markdown 표로 만든다.
//
// 사용법: node bench/summarize.js [회차] [TAG]   (기본 2회차, TAG 없음 = 기본 설정. 워밍업 영향을 줄이려고 2회차 값을 쓴다)
//         node bench/summarize.js 2 pool30    (EXTRA_ARGS + TAG=pool30으로 돌린 설정 변경 실험)
//         node bench/summarize.js 1 > out.md
//
// 목표치(bench/README.md 6절)를 모두 만족하면 "목표" 열에 ✅, 아니면 걸린 이유를 적는다.
// Hikari pending은 순간값이라 "지속"인지는 samples.txt를 보고 판단한다 (표에는 최댓값만).

const fs = require('fs');
const path = require('path');

const ROUND = parseInt(process.argv[2] || '2', 10);
const TAG = process.argv[3] || '';
const SUFFIX = TAG ? `-${TAG}` : '';
const RESULTS = path.join(__dirname, 'results');

const GOAL = { p95: 500, p99: 1000 };

const METHODS = [
    ['facade-synchronized', '1', 'Facade synchronized'],
    ['reentrant-lock', '1', 'ReentrantLock'],
    ['pessimistic', '2', '비관적 락'],
    ['optimistic-retry', '2', '낙관적 락 + 재시도'],
    ['conditional-update', '2', '조건부 UPDATE'],
    ['lettuce', '3', 'Lettuce 스핀 락'],
    ['redisson', '3', 'Redisson'],
    ['redis-decr', '4', 'Redis DECR'],
    ['redis-lua', '4', 'Redis Lua'],
];

function readJson(file) {
    return fs.existsSync(file) ? JSON.parse(fs.readFileSync(file, 'utf8')) : null;
}

function load(method, users, pattern) {
    const label = `${method}-u${users}-${pattern}-r${ROUND}${SUFFIX}`;
    const k6 = readJson(path.join(RESULTS, `${label}.k6.json`));
    const server = readJson(path.join(RESULTS, `${label}.server.json`));
    return k6 && server ? { label, k6, server } : null;
}

const ms = (v) => (v === null || v === undefined ? '-' : String(Math.round(v)));
const num = (v, digits = 0) => (v === null || v === undefined ? '-' : Number(v).toFixed(digits));

function judge(r) {
    const c = r.server.correctness;
    const o = r.k6.outcomes;
    const d = r.k6.orderDurationMs || {};
    const fails = [];
    if (c.orders !== c.totalStock || c.dbRemainingStock !== 0) fails.push('정확성');
    if (c.redisRemainingStock !== null && c.redisRemainingStock !== 0) fails.push('Redis 재고');
    const unavailable = o.ORDER_LOCK_TIMEOUT + o.ORDER_RETRY_EXHAUSTED + o.STOCK_NOT_LOADED;
    if (unavailable > 0) fails.push(`503 ${unavailable}`);
    const broken = o.SERVER_ERROR + o.TIMEOUT + o.NETWORK_ERROR + o.OTHER;
    if (broken > 0) fails.push(`오류 ${broken}`);
    if (r.k6.usersWithoutFinal > 0) fails.push(`미확정 ${r.k6.usersWithoutFinal}명`);
    if (d['p(95)'] >= GOAL.p95) fails.push('p95');
    if (d['p(99)'] >= GOAL.p99) fails.push('p99');
    return fails.length === 0 ? '✅' : `❌ ${fails.join(', ')}`;
}

function table(users, pattern) {
    const rows = [];
    for (const [method, stage, name] of METHODS) {
        const r = load(method, users, pattern);
        if (!r) continue;
        const c = r.server.correctness;
        const o = r.k6.outcomes;
        const d = r.k6.orderDurationMs || {};
        const f = r.k6.userFinalTimeMs || {};
        const s = r.server.serverMax;
        const unavailable = o.ORDER_LOCK_TIMEOUT + o.ORDER_RETRY_EXHAUSTED + o.STOCK_NOT_LOADED;
        const broken = o.SERVER_ERROR + o.TIMEOUT + o.NETWORK_ERROR + o.OTHER;
        rows.push([
            stage, name,
            `${c.orders}/${c.totalStock} (DB ${c.dbRemainingStock}${c.redisRemainingStock === null ? '' : `, Redis ${c.redisRemainingStock}`})`,
            r.k6.orderRequests, num(r.k6.throughputRps, 0),
            ms(d.med), ms(d['p(95)']), ms(d['p(99)']), ms(d.max),
            ms(f['p(95)']),
            o.CREATED, o.OUT_OF_STOCK, o.ALREADY_ORDERED, unavailable, broken, r.k6.usersWithoutFinal,
            num(s.hikariPending), num(s.tomcatBusyThreads), s.processCpu === null ? '-' : `${Math.round(s.processCpu * 100)}%`,
            judge(r),
        ]);
    }
    if (rows.length === 0) return null;

    const header = ['단계', '방식', '주문/재고 (남은 재고)', '요청 수', 'req/s', 'p50', 'p95', 'p99', 'max', '확정까지 p95',
        '201', '품절', '이미 참여', '503', '5xx·타임아웃', '미확정 사용자', 'Hikari 대기 max', 'Tomcat busy max', 'CPU max', '목표'];
    const lines = [
        `| ${header.join(' | ')} |`,
        `|${header.map(() => '---').join('|')}|`,
        ...rows.map((r) => `| ${r.join(' | ')} |`),
    ];
    return lines.join('\n');
}

const out = [`> ${ROUND}회차 결과${TAG ? ` (설정 변경: ${TAG})` : ''}. 시간 단위 ms. 목표: 주문 = 재고, 503·5xx·타임아웃·미확정 0, p95 < ${GOAL.p95}ms, p99 < ${GOAL.p99}ms`, ''];
const userCounts = new Set();
const patterns = new Set();
if (fs.existsSync(RESULTS)) {
    for (const f of fs.readdirSync(RESULTS)) {
        const m = f.match(/-u(\d+)-(once|burst)-r(\d+)(?:-([A-Za-z0-9_.]+))?\.server\.json$/);
        if (m && parseInt(m[3], 10) === ROUND && (m[4] || '') === TAG) {
            userCounts.add(parseInt(m[1], 10));
            patterns.add(m[2]);
        }
    }
}
for (const users of [...userCounts].sort((a, b) => a - b)) {
    for (const pattern of ['once', 'burst'].filter((p) => patterns.has(p))) {
        const t = table(users, pattern);
        if (t) out.push(`### 사용자 ${users}명, ${pattern === 'once' ? '동시 1회' : '연타'}`, '', t, '');
    }
}
if (out.length === 2) {
    out.push(`${ROUND}회차 결과가 없다 (${RESULTS}).`);
}
console.log(out.join('\n'));
