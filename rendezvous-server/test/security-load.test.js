'use strict';
// Kiểm thử bảo mật/tải/ổn định cho máy chủ rendezvous: dữ liệu rác, khung bất thường, kết nối treo, tràn giới hạn,
// thông lượng relay và nhiều phiên đồng thời. Chạy thật, in số đo thật.
const assert = require('assert');
const crypto = require('crypto');
const tls = require('tls');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { execFileSync } = require('child_process');
const { createRendezvous, send, FrameReader } = require('../server');

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'wds-sec-'));
function mkCert(dir) {
  fs.mkdirSync(dir, { recursive: true });
  execFileSync('openssl', ['req', '-x509', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:prime256v1', '-nodes',
    '-keyout', path.join(dir, 'key.pem'), '-out', path.join(dir, 'cert.pem'), '-days', '2', '-subj', '/CN=t'], { stdio: 'ignore' });
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const rawTls = (port) => new Promise((res, rej) => {
  const s = tls.connect({ port, host: '127.0.0.1', rejectUnauthorized: false }, () => res(s));
  s.on('error', () => {});
  s.once('error', rej);
});
function device() {
  const { publicKey, privateKey } = crypto.generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
  return {
    id: crypto.randomUUID(),
    pub: publicKey.export({ type: 'spki', format: 'der' }).toString('base64'),
    sign: (m) => crypto.sign('sha256', Buffer.from(m), { key: privateKey, dsaEncoding: 'der' }).toString('base64'),
  };
}
function client(s) {
  const q = []; const w = [];
  new FrameReader(s, (m) => { const x = w.shift(); if (x) x(m); else q.push(m); }, () => {});
  return { s, next: (ms = 3000) => new Promise((res, rej) => {
    const m = q.shift(); if (m) return res(m);
    const t = setTimeout(() => rej(new Error('timeout')), ms);
    w.push((v) => { clearTimeout(t); res(v); });
  }) };
}
async function login(port, d) {
  const c = client(await rawTls(port));
  send(c.s, { t: 'hello', id: d.id, pub: d.pub, nat: 'eim' });
  const ch = await c.next();
  send(c.s, { t: 'auth', sig: d.sign(`WDS-RDV-AUTH-v1|${ch.nonce}|${d.id}`) });
  const ok = await c.next();
  assert.strictEqual(ok.t, 'ok');
  return c;
}
async function alive(port) { const d = device(); const c = await login(port, d); c.s.destroy(); }
const frame = (obj) => { const b = Buffer.from(typeof obj === 'string' ? obj : JSON.stringify(obj)); const h = Buffer.alloc(4); h.writeUInt32BE(b.length); return Buffer.concat([h, b]); };

(async () => {
  const dataDir = path.join(tmp, 'srv');
  mkCert(dataDir);
  let crashed = null;
  process.on('uncaughtException', (e) => { crashed = e; });
  const rdv = createRendezvous({ dataDir, log: () => {}, preAuthMs: 1500, maxConnections: 60, maxUnauthPerIp: 25, connectPerMinute: 5 });
  const { port } = await rdv.listen(0, null);
  const results = [];
  const ok = (n, extra = '') => { console.log('  ok  ' + n + (extra ? '  ' + extra : '')); results.push(n); };

  // 1. Fuzz: khung/JSON bất thường, mọi kiểu giá trị trường. Máy chủ không được sập hay treo.
  const garbage = [
    frame('null'), frame('[]'), frame('42'), frame('"x"'), frame('{}'), frame('{"t":null}'), frame('{"t":{"a":1}}'),
    frame({ t: 'hello' }), frame({ t: 'hello', id: 5, pub: {} }), frame({ t: 'hello', id: crypto.randomUUID(), pub: 'AAAA' }),
    frame({ t: 'relay_join' }), frame({ t: 'relay_join', sid: {}, id: [] }), frame({ t: 'auth', sig: 1 }),
    Buffer.from([0, 0, 0, 0]), Buffer.from([0xff, 0xff, 0xff, 0xff, 1, 2, 3]), Buffer.from([0, 0, 0, 5, 0x7b]),
    crypto.randomBytes(1), crypto.randomBytes(100), crypto.randomBytes(65536), Buffer.from('GET / HTTP/1.1\r\n\r\n'),
  ];
  for (let i = 0; i < 100; i++) garbage.push(crypto.randomBytes(1 + Math.floor(Math.random() * 400)));
  for (const g of garbage) {
    try { const s = await rawTls(port); s.write(g); await sleep(5); s.destroy(); } catch (e) { /* bị đóng là được */ }
  }
  await sleep(100);
  assert.strictEqual(crashed, null, 'máy chủ ném ngoại lệ chưa bắt: ' + (crashed && crashed.stack));
  await alive(port);
  ok('fuzz ' + garbage.length + ' gói rác/khung bất thường trước xác thực: không sập, vẫn phục vụ');

  // 2. Fuzz sau xác thực
  const d1 = device();
  const c1 = await login(port, d1);
  for (const m of [null, [], 7, 'x', {}, { t: 5 }, { t: 'presence' }, { t: 'presence', id: 'x' }, { t: 'connect' }, { t: 'connect', to: {} },
    { t: 'connect', to: d1.id }, { t: '__proto__' }, { t: 'hello', id: d1.id }]) {
    try { c1.s.write(frame(m === null ? 'null' : m)); } catch (e) { break; }
    await sleep(5);
  }
  await sleep(100);
  assert.strictEqual(crashed, null, 'sập sau xác thực: ' + (crashed && crashed.stack));
  await alive(port);
  ok('fuzz thông điệp sau xác thực: không sập');

  // 3. Kết nối treo (slowloris) bị cắt
  const idle = await rawTls(port);
  let closed = false; idle.on('close', () => { closed = true; });
  await sleep(2300);
  assert.ok(closed, 'kết nối im lặng phải bị cắt sau preAuthMs');
  ok('kết nối treo trước xác thực bị cắt sau ~1.5s (cấu hình thật: 20s)');

  // 4. Giới hạn kết nối chưa xác thực trên mỗi IP
  const flood = [];
  for (let i = 0; i < 40; i++) { try { flood.push(await rawTls(port)); } catch (e) { /* bị từ chối */ } }
  await sleep(100);
  const stillOpen = flood.filter((s) => !s.destroyed).length;
  assert.ok(stillOpen <= 25, 'mở được ' + stillOpen + ' kết nối chưa xác thực từ một IP');
  flood.forEach((s) => s.destroy());
  await sleep(100);
  ok('tối đa ' + stillOpen + ' kết nối chưa xác thực/IP (giới hạn 25)');

  // 5. Giới hạn tốc độ connect
  const dB = device(); await login(port, dB);
  const c5 = await login(port, device());
  let limited = 0;
  for (let i = 0; i < 8; i++) { send(c5.s, { t: 'connect', to: dB.id }); const r = await c5.next(); if (r.reason === 'rate_limited') limited++; if (r.t === 'connect_ok') { /* mỗi phiên */ } }
  assert.ok(limited >= 1, 'không có rate_limited');
  ok('connect bị giới hạn tốc độ (' + limited + ' lần bị chặn / 8)');

  // 6. Thông lượng relay và nhiều phiên đồng thời (không giới hạn tốc độ connect cho phần này)
  rdv.close();
  const rdv2 = createRendezvous({ dataDir, log: () => {}, connectPerMinute: 1000, maxSessionsPerDevice: 10 });
  const { port: p2 } = await rdv2.listen(0, null);
  const SESSIONS = 20; const PER = 4 * 1024 * 1024;
  const pairs = [];
  for (let i = 0; i < SESSIONS; i++) pairs.push([device(), device()]);
  const logged = await Promise.all(pairs.map(async ([a, b]) => [await login(p2, a), await login(p2, b), a, b]));
  const t0 = Date.now();
  const outcomes = await Promise.all(logged.map(async ([ca, cb, a, b]) => {
    send(ca.s, { t: 'connect', to: b.id });
    const info = await ca.next(); await cb.next();
    const ra = client(await rawTls(p2)); const rb = client(await rawTls(p2));
    send(ra.s, { t: 'relay_join', sid: info.sid, id: a.id, sig: a.sign(`WDS-RDV-RELAY-v1|${info.sid}|${a.id}`) });
    send(rb.s, { t: 'relay_join', sid: info.sid, id: b.id, sig: b.sign(`WDS-RDV-RELAY-v1|${info.sid}|${b.id}`) });
    await ra.next(); await rb.next();
    const data = crypto.randomBytes(PER);
    const want = crypto.createHash('sha256').update(data).digest('hex');
    return new Promise((resolve, reject) => {
      const h = crypto.createHash('sha256'); let n = 0;
      rb.s.on('data', (d) => { h.update(d); n += d.length; if (n === PER) { const okh = h.digest('hex') === want; ra.s.destroy(); rb.s.destroy(); resolve(okh); } });
      ra.s.write(data);
      setTimeout(() => reject(new Error('relay timeout')), 30000);
    });
  }));
  const dt = (Date.now() - t0) / 1000;
  assert.ok(outcomes.every(Boolean), 'hash relay sai');
  const mb = SESSIONS * PER / 1048576;
  ok(SESSIONS + ' phiên relay đồng thời, mỗi phiên ' + (PER >> 20) + ' MiB, toàn bộ hash khớp', `${mb} MiB trong ${dt.toFixed(2)}s = ${(mb / dt).toFixed(0)} MiB/s tổng (loopback, TLS 2 lớp ở phía máy kiểm thử)`);
  logged.forEach(([a, b]) => { a.s.destroy(); b.s.destroy(); });

  // 7. Rò rỉ: sau khi mọi thứ đóng, không còn phiên/online
  await sleep(300);
  assert.strictEqual(rdv2.sessions.size, 0, 'còn phiên rò rỉ: ' + rdv2.sessions.size);
  assert.strictEqual(rdv2.online.size, 0, 'còn thiết bị online ma: ' + rdv2.online.size);
  ok('không rò rỉ phiên/thiết bị sau khi đóng');

  // 8. Một bên thả giữa chừng thì bên kia bị đóng
  const [x, y] = [device(), device()];
  const cx = await login(p2, x); const cy = await login(p2, y);
  send(cx.s, { t: 'connect', to: y.id }); const inf = await cx.next(); await cy.next();
  const rx = client(await rawTls(p2)); const ry = client(await rawTls(p2));
  send(rx.s, { t: 'relay_join', sid: inf.sid, id: x.id, sig: x.sign(`WDS-RDV-RELAY-v1|${inf.sid}|${x.id}`) });
  send(ry.s, { t: 'relay_join', sid: inf.sid, id: y.id, sig: y.sign(`WDS-RDV-RELAY-v1|${inf.sid}|${y.id}`) });
  await rx.next(); await ry.next();
  let otherClosed = false; ry.s.on('close', () => { otherClosed = true; });
  rx.s.destroy(); await sleep(200);
  assert.ok(otherClosed, 'bên còn lại không bị đóng');
  ok('một bên relay thả giữa chừng thì phiên đóng cả hai');

  assert.strictEqual(crashed, null);
  console.log(`\n${results.length} nhóm kiểm thử bảo mật/tải PASS`);
  rdv2.close();
  process.exit(0);
})().catch((e) => { console.error('FAIL', e); process.exit(1); });
