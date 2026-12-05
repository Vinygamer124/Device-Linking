'use strict';
// Kiểm thử đầu-cuối thật: hai "thiết bị" giả lập (khóa EC P-256 + chứng chỉ tự ký) qua máy chủ rendezvous thật,
// chuyển 8 MiB qua relay bằng TLS tương hỗ ghim chứng chỉ lồng bên trong, rồi kiểm tra băm.
const assert = require('assert');
const crypto = require('crypto');
const tls = require('tls');
const dgram = require('dgram');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { execFileSync } = require('child_process');
const { createRendezvous, send, FrameReader } = require('../server');

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'wds-rdv-'));
function mkCert(dir) {
  fs.mkdirSync(dir, { recursive: true });
  execFileSync('openssl', ['req', '-x509', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:prime256v1', '-nodes',
    '-keyout', path.join(dir, 'key.pem'), '-out', path.join(dir, 'cert.pem'), '-days', '2', '-subj', '/CN=t'], { stdio: 'ignore' });
  const key = fs.readFileSync(path.join(dir, 'key.pem'));
  const cert = fs.readFileSync(path.join(dir, 'cert.pem'));
  return { key, cert, fp: new crypto.X509Certificate(cert).fingerprint256.replace(/:/g, '').toLowerCase() };
}
function uuid() { return crypto.randomUUID(); }

function device(label) {
  const id = uuid();
  const tlsId = mkCert(path.join(tmp, label));
  // Khóa ký riêng cho xác thực rendezvous (trong app là cùng khóa Keystore; ở đây tách cho đơn giản).
  const { publicKey, privateKey } = crypto.generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
  const pub = publicKey.export({ type: 'spki', format: 'der' }).toString('base64');
  const sign = (msg) => crypto.sign('sha256', Buffer.from(msg), { key: privateKey, dsaEncoding: 'der' }).toString('base64');
  return { id, tlsId, pub, sign };
}

function open(port, fp) {
  return new Promise((resolve, reject) => {
    const s = tls.connect({
      port, host: '127.0.0.1', rejectUnauthorized: false, // ghim theo dấu vân tay như app
      checkServerIdentity: () => undefined,
    }, () => {
      const got = new crypto.X509Certificate(s.getPeerCertificate().raw).fingerprint256.replace(/:/g, '').toLowerCase();
      if (got !== fp) return reject(new Error('pin_mismatch'));
      const q = [];
      const waiters = [];
      const r = new FrameReader(s, (m) => { const w = waiters.shift(); if (w) w(m); else q.push(m); }, reject);
      resolve({
        s, r,
        next: () => new Promise((res) => { const m = q.shift(); if (m) res(m); else waiters.push(res); }),
      });
    });
    s.on('error', reject);
  });
}

async function login(dev, port, fp, nat = 'eim') {
  const c = await open(port, fp);
  send(c.s, { t: 'hello', id: dev.id, pub: dev.pub, nat });
  const ch = await c.next();
  if (ch.t !== 'challenge') return { c, reply: ch };
  send(c.s, { t: 'auth', sig: dev.sign(`WDS-RDV-AUTH-v1|${ch.nonce}|${dev.id}`) });
  return { c, reply: await c.next() };
}

async function stunQuery(port) {
  const u = dgram.createSocket('udp4');
  const txid = crypto.randomBytes(12);
  const req = Buffer.alloc(20);
  req.writeUInt16BE(1, 0); req.writeUInt32BE(0x2112a442, 4); txid.copy(req, 8);
  const res = await new Promise((resolve, reject) => {
    u.once('message', (m, r) => resolve({ m, r }));
    u.send(req, port, '127.0.0.1', (e) => e && reject(e));
    setTimeout(() => reject(new Error('stun_timeout')), 2000);
  });
  const m = res.m;
  assert.strictEqual(m.readUInt16BE(0), 0x0101);
  assert.ok(m.subarray(8, 20).equals(txid));
  assert.strictEqual(m.readUInt16BE(20), 0x0020);
  const port2 = m.readUInt16BE(26) ^ 0x2112;
  const ip = [0, 1, 2, 3].map((i) => m[28 + i] ^ [0x21, 0x12, 0xa4, 0x42][i]).join('.');
  const local = u.address().port;
  u.close();
  return { ip, port: port2, local };
}

(async () => {
  const dataDir = path.join(tmp, 'server');
  const sc = mkCert(dataDir);
  const rdv = createRendezvous({ dataDir, log: () => {}, sessionJoinMs: 3000 });
  const { port, stunPorts } = await rdv.listen(0, 0);
  const fp = rdv.fingerprint();
  assert.strictEqual(fp, sc.fp);
  let passed = 0;
  const ok = (name) => { passed++; console.log('  ok  ' + name); };

  const A = device('A'), B = device('B'), C = device('C');

  // 1. Xác thực
  const la = await login(A, port, fp);
  assert.strictEqual(la.reply.t, 'ok'); assert.strictEqual(la.reply.addr, '127.0.0.1');
  const lb = await login(B, port, fp);
  assert.strictEqual(lb.reply.t, 'ok');
  ok('xác thực ECDSA, server trả địa chỉ quan sát được');

  // 2. Chữ ký sai bị từ chối; id đã đăng ký với khóa khác bị từ chối
  const bad = await open(port, fp);
  send(bad.s, { t: 'hello', id: C.id, pub: C.pub, nat: 'eim' });
  const ch = await bad.next();
  send(bad.s, { t: 'auth', sig: A.sign(`WDS-RDV-AUTH-v1|${ch.nonce}|${C.id}`) }); // ký bằng khóa của A
  assert.strictEqual((await bad.next()).reason, 'bad_signature');
  const thief = await open(port, fp);
  send(thief.s, { t: 'hello', id: A.id, pub: C.pub, nat: 'eim' });
  assert.strictEqual((await thief.next()).reason, 'id_taken');
  ok('chữ ký sai và chiếm id bị chặn');

  // 3. Hiện diện
  send(la.c.s, { t: 'presence', id: B.id });
  assert.strictEqual((await la.c.next()).online, true);
  send(la.c.s, { t: 'presence', id: C.id });
  assert.strictEqual((await la.c.next()).online, false);
  send(la.c.s, { t: 'connect', to: C.id });
  assert.strictEqual((await la.c.next()).reason, 'offline');
  ok('presence và connect tới máy offline');

  // 4. Mở phiên
  send(la.c.s, { t: 'connect', to: B.id });
  const ca = await la.c.next();
  const inc = await lb.c.next();
  assert.strictEqual(ca.t, 'connect_ok'); assert.strictEqual(inc.t, 'incoming');
  assert.strictEqual(ca.sid, inc.sid); assert.strictEqual(inc.from, A.id);
  assert.strictEqual(inc.peer.addr, '127.0.0.1'); assert.strictEqual(ca.peer.nat, 'eim');
  const sid = ca.sid;
  ok('phiên được tạo, hai bên nhận địa chỉ của nhau');

  // 5. Kẻ thứ ba / chữ ký sai không join được relay
  const lc = await login(C, port, fp);
  const evil = await open(port, fp);
  send(evil.s, { t: 'relay_join', sid, id: C.id, sig: C.sign(`WDS-RDV-RELAY-v1|${sid}|${C.id}`) });
  assert.strictEqual((await evil.next()).reason, 'forbidden');
  const evil2 = await open(port, fp);
  send(evil2.s, { t: 'relay_join', sid, id: A.id, sig: C.sign(`WDS-RDV-RELAY-v1|${sid}|${A.id}`) });
  assert.strictEqual((await evil2.next()).reason, 'bad_signature');
  ok('relay chỉ nhận đúng hai thiết bị và đúng chữ ký');

  // 6. Relay + TLS tương hỗ ghim chứng chỉ lồng bên trong; 8 MiB
  const ra = await open(port, fp);
  const rb = await open(port, fp);
  send(ra.s, { t: 'relay_join', sid, id: A.id, sig: A.sign(`WDS-RDV-RELAY-v1|${sid}|${A.id}`) });
  send(rb.s, { t: 'relay_join', sid, id: B.id, sig: B.sign(`WDS-RDV-RELAY-v1|${sid}|${B.id}`) });
  assert.strictEqual((await ra.next()).t, 'relay_ready');
  assert.strictEqual((await rb.next()).t, 'relay_ready');

  const payload = crypto.randomBytes(8 * 1024 * 1024);
  const want = crypto.createHash('sha256').update(payload).digest('hex');
  const gotHash = await new Promise((resolve, reject) => {
    const serverSide = new tls.TLSSocket(rb.s, { isServer: true, key: B.tlsId.key, cert: B.tlsId.cert, requestCert: true, rejectUnauthorized: false });
    serverSide.on('error', reject);
    serverSide.on('secureConnect', () => {});
    const h = crypto.createHash('sha256');
    let n = 0;
    serverSide.on('data', (d) => { h.update(d); n += d.length; if (n === payload.length) resolve({ hash: h.digest('hex'), peerFp: new crypto.X509Certificate(serverSide.getPeerCertificate().raw).fingerprint256.replace(/:/g, '').toLowerCase() }); });
    const clientSide = tls.connect({
      socket: ra.s, key: A.tlsId.key, cert: A.tlsId.cert, rejectUnauthorized: false, checkServerIdentity: () => undefined,
    }, () => {
      const seen = new crypto.X509Certificate(clientSide.getPeerCertificate().raw).fingerprint256.replace(/:/g, '').toLowerCase();
      if (seen !== B.tlsId.fp) return reject(new Error('inner pin mismatch'));
      clientSide.write(payload);
    });
    clientSide.on('error', reject);
  });
  assert.strictEqual(gotHash.hash, want);
  assert.strictEqual(gotHash.peerFp, A.tlsId.fp);
  ok('relay chuyển 8 MiB qua TLS tương hỗ đầu-cuối, hash khớp, cả hai bên thấy đúng chứng chỉ của nhau');

  // 7. Phiên không ai join sẽ hết hạn
  send(la.c.s, { t: 'connect', to: B.id });
  const ca2 = await la.c.next(); await lb.c.next();
  await new Promise((r) => setTimeout(r, 3300));
  assert.ok(!rdv.sessions.has(ca2.sid));
  ok('phiên không dùng tự hết hạn');

  // 8. Ping, STUN
  send(la.c.s, { t: 'ping' });
  assert.strictEqual((await la.c.next()).t, 'pong');
  const q1 = await stunQuery(stunPorts[0]);
  assert.strictEqual(q1.ip, '127.0.0.1'); assert.strictEqual(q1.port, q1.local);
  const q2 = await stunQuery(stunPorts[1]);
  assert.strictEqual(q2.port, q2.local);
  ok('ping và STUN binding (XOR-MAPPED-ADDRESS) đúng');

  // 9. Khởi động lại vẫn nhớ khóa thiết bị (TOFU bền vững)
  await new Promise((r) => setTimeout(r, 700));
  assert.ok(JSON.parse(fs.readFileSync(path.join(dataDir, 'devices.json'), 'utf8'))[A.id]);
  ok('devices.json lưu khóa công khai');

  console.log(`\n${passed} nhóm kiểm thử PASS`);
  rdv.close();
  process.exit(0);
})().catch((e) => { console.error('FAIL', e); process.exit(1); });
