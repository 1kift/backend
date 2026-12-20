// 서버 지표 샘플러. bench/run.sh가 k6 실행 동안 띄워 두고 끝나면 종료한다.
// 사용법: node bench/sampler.js <APP_URL> <출력 파일> [간격 ms, 기본 500]
// 출력: 한 줄에 "epoch_ms hikari_active hikari_pending tomcat_busy process_cpu" (지표 하나라도 못 받은 회차는 버린다)

const fs = require('fs');

const [appUrl, out, intervalArg] = process.argv.slice(2);
if (!appUrl || !out) {
    console.error('사용법: node bench/sampler.js <APP_URL> <출력 파일> [간격 ms]');
    process.exit(2);
}
const INTERVAL_MS = parseInt(intervalArg || '500', 10);
const METRICS = ['hikaricp.connections.active', 'hikaricp.connections.pending', 'tomcat.threads.busy', 'process.cpu.usage'];

fs.writeFileSync(out, `epoch_ms ${METRICS.join(' ')}\n`);

async function read(name) {
    const res = await fetch(`${appUrl}/actuator/metrics/${name}`, { signal: AbortSignal.timeout(INTERVAL_MS * 4) });
    if (!res.ok) throw new Error(`${name} ${res.status}`);
    const body = await res.json();
    return body.measurements[0].value;
}

async function tick() {
    const at = Date.now();
    try {
        const values = await Promise.all(METRICS.map(read));
        fs.appendFileSync(out, `${at} ${values.join(' ')}\n`);
    } catch (e) {
        // 서버가 바쁘거나 종료 중이면 그 회차는 건너뛴다
    }
}

setInterval(tick, INTERVAL_MS);
tick();
process.on('SIGTERM', () => process.exit(0));
process.on('SIGINT', () => process.exit(0));
