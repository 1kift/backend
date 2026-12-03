// Kift V3 smoke test. Node.js 22+; both chat servers and Redis must be running.
import { randomUUID } from 'node:crypto';
import { execFileSync } from 'node:child_process';
const ports = [8081, 8082];
const run = randomUUID().slice(0, 8);
const clients = [];
let failed = 0;
const delay = ms => new Promise(r => setTimeout(r, ms));
const check = (ok, name, detail = '') => {
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? ' : ' + detail : ''}`);
  if (!ok) failed++;
};
async function until(fn, timeout = 8000) {
  const end = Date.now() + timeout;
  while (Date.now() < end) {
    const result = fn();
    if (result) return result;
    await delay(50);
  }
  return null;
}
function openClient(port) {
  const ws = new WebSocket(`ws://localhost:${port}/ws/chat`);
  const c = { port, ws, connected: false, frames: [], error: '' };
  clients.push(c);
  const send = (cmd, headers, body = '') => ws.send(cmd + '\n' + Object.entries(headers).map(([k,v]) => `${k}:${v}`).join('\n') + '\n\n' + body + '\0');
  c.send = send;
  let buffer = '';
  ws.addEventListener('open', () => send('CONNECT', {'accept-version':'1.2',host:'localhost','heart-beat':'0,0'}));
  ws.addEventListener('error', () => { c.error = 'WebSocket error'; });
  ws.addEventListener('message', e => {
    buffer += e.data;
    let i;
    while ((i = buffer.indexOf('\0')) >= 0) {
      const frame = buffer.slice(0,i).replace(/^\s+/, '');
      buffer = buffer.slice(i+1);
      const split = frame.indexOf('\n\n');
      const header = split < 0 ? frame : frame.slice(0,split);
      const body = split < 0 ? '' : frame.slice(split+2);
      const [cmd, ...lines] = header.split('\n');
      const h = Object.fromEntries(lines.filter(x => x.includes(':')).map(x => [x.slice(0,x.indexOf(':')),x.slice(x.indexOf(':')+1)]));
      if (cmd === 'CONNECTED') {
        send('SUBSCRIBE', {id:'chat',destination:'/topic/chat',ack:'auto'});
        send('SUBSCRIBE', {id:'errors',destination:'/user/queue/errors',ack:'auto'});
        c.connected = true;
      } else if (cmd === 'MESSAGE') {
        try { c.frames.push({sub:h.subscription, data:JSON.parse(body)}); } catch { c.error = 'Invalid JSON message'; }
      } else if (cmd === 'ERROR') { c.error = body || h.message || 'STOMP error'; }
    }
  });
  return c;
}
async function getHistory(port) {
  const res = await fetch(`http://localhost:${port}/api/v1/chats`, {signal:AbortSignal.timeout(5000)});
  const json = await res.json();
  return {status:res.status, json};
}
function publish(c, nickname, content) {
  c.send('SEND', {destination:'/app/chat/send','content-type':'application/json'}, JSON.stringify({nickname,content}));
}
const find = (c, content) => c.frames.find(f=>f.sub==='chat' && f.data.content===content)?.data;
async function main() {
  if (typeof WebSocket !== 'function') throw new Error('Node.js 22+ with native WebSocket is required.');
  console.log(`Kift V3 smoke test [${run}]`);
  console.log('Sends two test messages and one invalid request to the running local servers.');
  for (const p of ports) {
    const h = await getHistory(p);
    check(h.status===200 && h.json.success===true && Array.isArray(h.json.data) && h.json.data.length<=30, `GET ${p} /api/v1/chats`, `HTTP ${h.status}`);
    const res = await fetch(`http://localhost:${p}/api/v1/chats`, {method:'POST',signal:AbortSignal.timeout(5000)});
    const j = await res.json();
    check(res.status===405 && j.success===false && j.error?.code==='METHOD_NOT_ALLOWED', `POST ${p} common error`, `HTTP ${res.status}`);
  }
  const [a,b] = ports.map(openClient);
  const connected = await until(()=>a.connected && b.connected);
  check(!!connected,'STOMP connection to both servers', [a.error,b.error].filter(Boolean).join('; '));
  if (!connected) throw new Error('Cannot continue STOMP tests.');
  // Simple Broker has no subscription receipts. Allow subscriptions to be processed.
  await delay(700);
  const ids = [];
  for (const c of [a,b]) {
    const content = `Kift-test-${run}-${c.port}`;
    publish(c,'V3-test',content);
    const received = await until(()=>find(a,content) && find(b,content));
    const x=find(a,content), y=find(b,content);
    const ok=!!received && !!x?.chatId && x.chatId===y?.chatId && x.nickname==='V3-test' && y.nickname==='V3-test' && !!x.createdAt && !!y.createdAt && !('eventId' in x) && !('eventId' in y);
    check(ok, `SEND ${c.port} -> receive on 8081 and 8082`,x?.chatId || 'message not received');
    if (x?.chatId) ids.push(x.chatId);
  }
  for (const p of ports) {
    const h=await getHistory(p);
    const data=Array.isArray(h.json.data)?h.json.data:[];
    check(h.status===200 && h.json.success===true && ids.length===2 && ids.every(id=>data.some(m=>m.chatId===id)), `Saved messages visible in REST history ${p}`);
  }
  publish(a,'V3-test',' ');
  const error=await until(()=>a.frames.find(f=>f.sub==='errors' && f.data.code==='VALIDATION_ERROR'));
  check(!!error,'Blank message rejected with private VALIDATION_ERROR');
  check(!b.frames.some(f=>f.sub==='errors' && f.data.code==='VALIDATION_ERROR'),'Validation error not sent to other client');
  try {
    const redis=(...args)=>execFileSync('docker',['exec','kift-redis','redis-cli','--raw',...args],{encoding:'utf8',timeout:5000,stdio:['ignore','pipe','pipe']}).trim();
    const count=Number(redis('LLEN','chat:history:global'));
    const ttl=Number(redis('TTL','chat:history:global'));
    const subs=Number(redis('PUBSUB','NUMSUB','chat:broadcast').split(/\r?\n/).at(-1));
    check(Number.isInteger(count)&&count>=2&&count<=100,'Redis List count',String(count));
    check(ttl===-1,'Redis key has no TTL',String(ttl));
    check(subs>=2,'Redis Pub/Sub subscribers',String(subs));
  } catch (e) { console.log('SKIP  Redis direct checks (Docker/container unavailable): '+e.message); }
  console.log(`\n${failed ? 'FAIL' : 'PASS'}: ${failed} failed checks (SKIP not verified).`);
  console.log('Not covered: browser UI, reconnect, exact 100/30 boundaries, 24h cutoff, load/failure recovery.');
}
try { await main(); } catch(e) { console.error('ABORT:',e.message); failed++; }
finally { for(const c of clients) { try { c.ws.close(); } catch {} } }
process.exitCode = failed ? 1 : 0;
