// Kift R-9 isolated regression test. Node.js 22+. Local test environment only.
// Requires dedicated Docker Redis kift-redis-r9, host port 16379, label kift.r9=true,
// and a chat server at 127.0.0.1:18081 connected to that Redis.
import { randomUUID } from 'node:crypto';
import { execFileSync } from 'node:child_process';

const CONTAINER = 'kift-redis-r9';
const KEY = 'chat:history:global';
const PORT = 18081;
const BASE = `http://127.0.0.1:${PORT}`;
const RUN = randomUUID().slice(0, 8);
const delay = ms => new Promise(resolve => setTimeout(resolve, ms));
let failed = 0, passed = 0, owned = false, client;
function check(ok, label, detail = '') {
    console.log(`${ok ? 'PASS' : 'FAIL'}  ${label}${detail ? ' : ' + detail : ''}`);
    if (ok) passed++; else failed++;
    return ok;
}
function requireCheck(ok, label, detail = '') {
    if (!check(ok, label, detail)) throw new Error(`Cannot continue: ${label}`);
}
function docker(args, input) {
    return execFileSync('docker', args, {
        encoding: 'utf8', timeout: 15000, input,
        stdio: [input === undefined ? 'ignore' : 'pipe', 'pipe', 'pipe']
    }).trim();
}
function redis(...args) {
    const out = docker(['exec', CONTAINER, 'redis-cli', '--raw', ...args]);
    if (/^(ERR|WRONGTYPE|NOAUTH|READONLY|LOADING)\b/.test(out)) throw new Error(out);
    return out;
}
function number(...args) {
    const result = redis(...args);
    if (!/^-?\d+$/.test(result)) throw new Error(`Unexpected Redis reply: ${result}`);
    return Number(result);
}
function guard() {
    const [info] = JSON.parse(docker(['inspect', CONTAINER]));
    const ports = info.NetworkSettings.Ports?.['6379/tcp'] || [];
    const safe = info.Name === '/' + CONTAINER && info.State.Running &&
        info.Config.Labels?.['kift.r9'] === 'true' &&
        ports.some(p => p.HostIp === '127.0.0.1' && p.HostPort === '16379');
    if (!safe) throw new Error('Dedicated R-9 Redis guard failed. No data changed.');
    if (redis('PING') !== 'PONG') throw new Error('Test Redis unavailable.');
    // Reject any preexisting history, even on the dedicated instance.
    if (number('EXISTS', KEY) !== 0) throw new Error('Test history key already exists. Use a fresh dedicated test container; no data changed.');
}
function resp(args) {
    const parts = [Buffer.from(`*${args.length}\r\n`)];
    for (const arg of args) {
        const b = Buffer.from(String(arg), 'utf8');
        parts.push(Buffer.from(`$${b.length}\r\n`), b, Buffer.from('\r\n'));
    }
    return Buffer.concat(parts);
}
function seed(messages) {
    // This function only runs against the guarded disposable Redis container.
    redis('DEL', KEY);
    if (!messages.length) return;
    const input = resp(['RPUSH', KEY, ...messages.map(m => JSON.stringify(m))]);
    const result = docker(['exec', '-i', CONTAINER, 'redis-cli', '--pipe'], input);
    if (!/errors:\s*0,\s*replies:\s*1\b/.test(result)) throw new Error('Redis fixture setup failed: ' + result);
}
function seoulTime(ageMs) {
    return new Date(Date.now() - ageMs + 9 * 3600000).toISOString().slice(0, -1);
}
function fixture(label, ageMs) {
    return {chatId: randomUUID(), nickname: 'R9-test', content: `R9-${RUN}-${label}`, createdAt: seoulTime(ageMs)};
}
async function history() {
    const response = await fetch(BASE + '/api/v1/chats', {signal: AbortSignal.timeout(10000)});
    return {status: response.status, json: await response.json()};
}
function dataOf(h) {
    if (h.status !== 200 || h.json.success !== true || !Array.isArray(h.json.data)) {
        throw new Error(`Unexpected history response: HTTP ${h.status} ${JSON.stringify(h.json)}`);
    }
    return h.json.data;
}
const sameIds = (actual, expected) => actual.length === expected.length && actual.every((m, i) => m.chatId === expected[i].chatId);
async function until(fn, timeout = 8000) {
    const end = Date.now() + timeout;
    while (Date.now() < end) {
        const result = fn();
        if (result) return result;
        await delay(25);
    }
    return null;
}
function openClient() {
    const ws = new WebSocket(`ws://127.0.0.1:${PORT}/ws/chat`);
    const c = {ws, connected: false, frames: [], error: ''};
    let buffer = '';
    c.send = (cmd, headers, body = '') => ws.send(cmd + '\n' + Object.entries(headers).map(([k,v]) => `${k}:${v}`).join('\n') + '\n\n' + body + '\0');
    ws.addEventListener('open', () => c.send('CONNECT', {'accept-version':'1.2', host:'127.0.0.1', 'heart-beat':'0,0'}));
    ws.addEventListener('error', () => { c.error = 'WebSocket error'; });
    ws.addEventListener('close', () => { c.connected = false; });
    ws.addEventListener('message', e => {
        buffer += e.data;
        let i;
        while ((i = buffer.indexOf('\0')) >= 0) {
            const frame = buffer.slice(0, i).replace(/^\s+/, '');
            buffer = buffer.slice(i + 1);
            const split = frame.indexOf('\n\n');
            if (split < 0) continue;
            const [cmd, ...lines] = frame.slice(0, split).split('\n');
            const headers = Object.fromEntries(lines.filter(l => l.includes(':')).map(l => [l.slice(0,l.indexOf(':')), l.slice(l.indexOf(':')+1)]));
            const body = frame.slice(split+2);
            if (cmd === 'CONNECTED') {
                c.send('SUBSCRIBE', {id:'chat', destination:'/topic/chat', ack:'auto'});
                c.send('SUBSCRIBE', {id:'errors', destination:'/user/queue/errors', ack:'auto'});
                c.connected = true;
            } else if (cmd === 'MESSAGE') {
                try { c.frames.push({sub:headers.subscription, data:JSON.parse(body)}); }
                catch { c.error = 'Invalid JSON'; }
            } else if (cmd === 'ERROR') c.error = body || headers.message || 'STOMP error';
        }
    });
    return c;
}
function publish(content) {
    client.send('SEND', {destination:'/app/chat/send', 'content-type':'application/json'}, JSON.stringify({nickname:'R9-test', content}));
}
async function main() {
    if (typeof WebSocket !== 'function') throw new Error('Node.js 22+ is required.');
    console.log(`Kift V3 R-9 isolated regression [${RUN}]`);
    console.log('Only dedicated Redis kift-redis-r9 and server port 18081 are used.');
    guard();
    owned = true;
    // Prove the running REST server reads the isolated Redis before sending messages.
    const marker = fixture('isolation-marker', 0);
    seed([marker]);
    const markerResult = dataOf(await history());
    requireCheck(sameIds(markerResult, [marker]), 'REST server uses isolated Redis');
    const subs = numberFromPubSub();
    requireCheck(subs === 1, 'Exactly one isolated Redis subscriber', String(subs));
    seed([]);
    check(dataOf(await history()).length === 0, 'Empty history returns []');
    client = openClient();
    requireCheck(!!(await until(() => client.connected)), 'STOMP connected', client.error);
    // Spring Simple Broker does not guarantee subscription receipts.
    await delay(700);
    const sent = [];
    // Start with 101 sequential real STOMP sends; 105 exercises repeated trimming.
    for (let i = 1; i <= 105; i++) {
        const content = `R9-${RUN}-send-${i}`;
        publish(content);
        const received = await until(() => client.frames.find(f => f.sub === 'chat' && f.data.content === content)?.data);
        if (!received?.chatId) throw new Error(`Message ${i} not received: ${client.error}`);
        sent.push(received);
        if ([29,30,31,99,100,101,105].includes(i)) {
            const count = number('LLEN', KEY);
            check(count === Math.min(i,100), `List count after ${i} sends`, String(count));
            const result = dataOf(await history());
            check(sameIds(result, sent.slice(-30)), `REST latest ${Math.min(i,30)} after ${i} sends`, `${result.length} messages`);
        }
    }
    const stored = redis('LRANGE', KEY, '0', '-1').split(/\r?\n/).filter(Boolean).map(JSON.parse);
    check(sameIds(stored, sent.slice(-100)), 'Exactly latest 100 retained in FIFO order');
    check(new Set(sent.map(m => m.chatId)).size === 105, '105 unique message IDs');
    check(number('TTL', KEY) === -1, 'No Redis key TTL');

    console.log('\n24-hour history fixtures (KST; no changes to system clock)');
    const day = 24 * 3600000;
    const expired = fixture('older-than-24h', day + 120000);
    const justValid = fixture('younger-than-24h', day - 120000);
    const recent = fixture('recent', 60000);
    seed([expired, justValid, recent]);
    check(sameIds(dataOf(await history()), [justValid,recent]), '24h cutoff: older excluded, younger included (±2min)');
    check(number('LLEN', KEY) === 3, 'Expired messages remain physically stored (read filter only)');
    const valids = Array.from({length:35}, (_,i) => fixture(`valid-${i}`, (36-i)*60000));
    const oldTail = Array.from({length:5}, (_,i) => fixture(`old-tail-${i}`, day+3600000));
    seed([...valids, ...oldTail]);
    check(sameIds(dataOf(await history()), valids.slice(-30)), 'Filter before limiting to latest 30 (out-of-order timestamps)');
    seed([expired, ...oldTail]);
    check(dataOf(await history()).length === 0, 'All messages expired returns []');
    seed([]);
    check(dataOf(await history()).length === 0, 'Missing key returns []');

    console.log('\nControlled Redis command failure (WRONGTYPE; isolated key only)');
    redis('SET', KEY, `R9-${RUN}-wrongtype`);
    const errorResponse = await history();
    check(errorResponse.status === 500 && errorResponse.json.success === false && errorResponse.json.error?.code === 'INTERNAL_ERROR', 'REST read failure uses common error', `HTTP ${errorResponse.status}`);
    const before = client.frames.length;
    const badContent = `R9-${RUN}-storage-error`;
    publish(badContent);
    const error = await until(() => client.frames.slice(before).find(f => f.sub === 'errors' && f.data.code === 'CHAT_STORAGE_FAILED'));
    check(!!error, 'Redis write failure sends private CHAT_STORAGE_FAILED');
    await delay(500);
    check(!client.frames.slice(before).some(f => f.sub === 'chat' && f.data.content === badContent), 'Failed storage is not broadcast');
    seed([]);
    const recovery = `R9-${RUN}-after-error`;
    publish(recovery);
    const received = await until(() => client.frames.find(f => f.sub === 'chat' && f.data.content === recovery)?.data);
    check(!!received && sameIds(dataOf(await history()), [received]), 'Normal write/read after removing wrong type');
}
function numberFromPubSub() {
    const out = redis('PUBSUB','NUMSUB','chat:broadcast').split(/\r?\n/).at(-1);
    if (!/^\d+$/.test(out)) throw new Error('Unexpected NUMSUB reply');
    return Number(out);
}
try { await main(); }
catch (e) { console.error('ABORT:', e.message); failed++; }
finally {
    if (client) { try { client.ws.close(); } catch {} }
    if (owned) {
        try { redis('DEL', KEY); console.log('CLEANUP: isolated test key removed.'); }
        catch(e) { console.error('CLEANUP FAILED (stop disposable container):', e.message); failed++; }
    }
}
console.log(`\n${failed ? 'FAIL' : 'PASS'}: ${passed} passed, ${failed} failed.`);
console.log('Not covered: exact same-instant 24h equality, actual Redis disconnect/reconnect, publish-only failure, browser reconnect, concurrency/load.');
process.exitCode = failed ? 1 : 0;
