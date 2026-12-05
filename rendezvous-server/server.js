'use strict';
/**
 * Rendezvous + relay + STUN cho Wireless Distributed Storage. Không phụ thuộc gói ngoài (Node >= 18).
 *
 * Máy chủ này KHÔNG tin cậy về nội dung: mọi dữ liệu giữa hai thiết bị được bảo vệ bằng TLS tương hỗ (ghim chứng chỉ
 * của từng thiết bị) và AES-256-GCM từ đầu cuối; máy chủ chỉ thấy siêu dữ liệu (ai nối với ai, IP, lượng byte).
 *
 * Giao thức (TLS, chứng chỉ tự ký được app ghim theo dấu vân tay), khung [4 byte độ dài BE][JSON]:
 *   Điều khiển: C→S hello{id,pub,nat} → S→C challenge{nonce} → C→S auth{sig} → S→C ok{addr,port}
 *     presence{id}, connect{to}, ping. S→C: incoming{sid,from,peer}, connect_ok{sid,peer}, pong, error.
 *   Chuyển tiếp: kết nối TLS mới, C→S relay_join{sid,id,sig} → S→C relay_ready (khi đủ hai bên) rồi là byte thô.
 * Chữ ký: ECDSA P-256 SHA-256 (DER) trên chuỗi "WDS-RDV-AUTH-v1|<nonce b64>|<id>" hoặc "WDS-RDV-RELAY-v1|<sid>|<id>".
 */
const tls = require('tls');
const net = require('net');
const dgram = require('dgram');
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const MAX_FRAME = 16 * 1024;

function stripV6(addr) {
  return addr && addr.startsWith('::ffff:') ? addr.slice(7) : addr;
}

/** Bộ đọc khung; sau khi chuyển sang chế độ thô thì phần dư được trả về qua takeRest(). */
class FrameReader {
  constructor(sock, onFrame, onError) {
    this.sock = sock;
    this.buf = Buffer.alloc(0);
    this.onFrame = onFrame;
    this.onError = onError;
    this.raw = false;
    this.handler = (d) => this.push(d);
    sock.on('data', this.handler);
  }
  push(d) {
    this.buf = Buffer.concat([this.buf, d]);
    while (!this.raw && this.buf.length >= 4) {
      const n = this.buf.readUInt32BE(0);
      if (n < 1 || n > MAX_FRAME) return this.onError(new Error('bad_frame'));
      if (this.buf.length < 4 + n) return;
      const body = this.buf.subarray(4, 4 + n);
      this.buf = this.buf.subarray(4 + n);
      let msg;
      try { msg = JSON.parse(body.toString('utf8')); } catch (e) { return this.onError(new Error('bad_json')); }
      // Chỉ nhận đối tượng JSON thuần: null/mảng/số từng làm sập máy chủ (TypeError chưa bắt) trước khi sửa.
      if (msg === null || typeof msg !== 'object' || Array.isArray(msg)) return this.onError(new Error('bad_message'));
      try {
        this.onFrame(msg);
      } catch (e) {
        return this.onError(e); // lỗi trong xử lý một kết nối không được làm chết cả tiến trình
      }
    }
  }
  detach() {
    this.raw = true;
    this.sock.pause();
    this.sock.removeListener('data', this.handler);
    const rest = this.buf;
    this.buf = Buffer.alloc(0);
    return rest;
  }
}

function send(sock, obj) {
  if (sock.destroyed) return;
  const body = Buffer.from(JSON.stringify(obj), 'utf8');
  const head = Buffer.alloc(4);
  head.writeUInt32BE(body.length, 0);
  sock.write(Buffer.concat([head, body]));
}

function createRendezvous(opts) {
  const o = Object.assign({
    dataDir: './data',
    relayMaxBytes: 50 * 1024 ** 3,
    relayIdleMs: 120000,
    sessionJoinMs: 30000,
    connectPerMinute: 30,
    maxSessionsPerDevice: 4,
    maxSessions: 500,
    maxDevices: 10000,
    preAuthMs: 20000,
    maxConnections: 2000,
    maxUnauthPerIp: 25,
    log: (...a) => console.log(new Date().toISOString(), ...a),
  }, opts);

  fs.mkdirSync(o.dataDir, { recursive: true });
  const devFile = path.join(o.dataDir, 'devices.json');
  /** id → SPKI DER (base64). Lưu lần đầu thấy (TOFU) để chặn kẻ khác chiếm id sau này. */
  const known = new Map();
  try {
    for (const [k, v] of Object.entries(JSON.parse(fs.readFileSync(devFile, 'utf8')))) known.set(k, v);
  } catch (e) { /* lần chạy đầu */ }
  let saveTimer = null;
  function persist() {
    if (saveTimer) return;
    saveTimer = setTimeout(() => {
      saveTimer = null;
      fs.writeFileSync(devFile + '.tmp', JSON.stringify(Object.fromEntries(known)));
      fs.renameSync(devFile + '.tmp', devFile);
    }, 500);
  }

  /** id → {sock, addr, port, nat, hits[]} */
  const online = new Map();
  /** sid → {a, b, createdAt, joined:{a,b}, timer} */
  const sessions = new Map();
  const perDeviceSessions = new Map();

  const keyOf = (spkiB64) => crypto.createPublicKey({ key: Buffer.from(spkiB64, 'base64'), format: 'der', type: 'spki' });

  function verify(spkiB64, message, sigB64) {
    try {
      return crypto.verify('sha256', Buffer.from(message), { key: keyOf(spkiB64), dsaEncoding: 'der' }, Buffer.from(sigB64, 'base64'));
    } catch (e) { return false; }
  }

  function validPub(spkiB64) {
    try {
      const k = keyOf(spkiB64);
      return k.asymmetricKeyType === 'ec' && k.asymmetricKeyDetails.namedCurve === 'prime256v1';
    } catch (e) { return false; }
  }

  function endSession(sid, reason) {
    const s = sessions.get(sid);
    if (!s) return;
    sessions.delete(sid);
    clearTimeout(s.timer);
    for (const id of [s.a, s.b]) perDeviceSessions.set(id, Math.max(0, (perDeviceSessions.get(id) || 1) - 1));
    for (const side of ['a', 'b']) if (s.joined[side]) s.joined[side].destroy();
    if (reason) o.log('session', sid.slice(0, 8), 'end', reason);
  }

  function handleControl(sock, first, reader) {
    let id = null;
    let authed = false;
    let nonce = null;
    let pubB64 = null;
    let natHint = 'unknown';
    const addr = stripV6(sock.remoteAddress);
    const port = sock.remotePort;
    let handler = null;

    const fail = (reason) => { send(sock, { t: 'error', reason }); sock.end(); };

    handler = (m) => {
      if (m.t === 'auth') {
        if (authed || !nonce) return fail('protocol');
        const msg = `WDS-RDV-AUTH-v1|${nonce}|${id}`;
        if (typeof m.sig !== 'string' || !verify(pubB64, msg, m.sig)) return fail('bad_signature');
        if (!known.has(id)) {
          if (known.size >= o.maxDevices) return fail('server_full');
          known.set(id, pubB64);
          persist();
        }
        const old = online.get(id);
        if (old && old.sock !== sock) { send(old.sock, { t: 'error', reason: 'replaced' }); old.sock.end(); }
        online.set(id, { sock, addr, port, nat: natHint, hits: [] });
        authed = true;
        sock.release();
        send(sock, { t: 'ok', addr, port, v: 1 });
        o.log('online', id.slice(0, 8), addr);
        return;
      }
      if (!authed) return fail('not_authed');
      switch (m.t) {
        case 'ping': return send(sock, { t: 'pong' });
        case 'presence': {
          if (typeof m.id !== 'string' || !UUID.test(m.id)) return fail('bad_id');
          return send(sock, { t: 'presence', id: m.id, online: online.has(m.id) });
        }
        case 'connect': {
          if (typeof m.to !== 'string' || !UUID.test(m.to) || m.to === id) return send(sock, { t: 'error', reason: 'bad_id', ref: 'connect' });
          const me = online.get(id);
          const now = Date.now();
          me.hits = me.hits.filter((x) => now - x < 60000);
          if (me.hits.length >= o.connectPerMinute) return send(sock, { t: 'error', reason: 'rate_limited', ref: 'connect' });
          me.hits.push(now);
          const peer = online.get(m.to);
          if (!peer) return send(sock, { t: 'error', reason: 'offline', ref: 'connect' });
          if (sessions.size >= o.maxSessions ||
              (perDeviceSessions.get(id) || 0) >= o.maxSessionsPerDevice ||
              (perDeviceSessions.get(m.to) || 0) >= o.maxSessionsPerDevice) {
            return send(sock, { t: 'error', reason: 'busy', ref: 'connect' });
          }
          const sid = crypto.randomBytes(16).toString('hex');
          const s = { a: id, b: m.to, createdAt: now, joined: { a: null, b: null }, timer: null };
          s.timer = setTimeout(() => endSession(sid, 'join_timeout'), o.sessionJoinMs);
          sessions.set(sid, s);
          perDeviceSessions.set(id, (perDeviceSessions.get(id) || 0) + 1);
          perDeviceSessions.set(m.to, (perDeviceSessions.get(m.to) || 0) + 1);
          send(sock, { t: 'connect_ok', sid, peer: { addr: peer.addr, port: peer.port, nat: peer.nat } });
          send(peer.sock, { t: 'incoming', sid, from: id, peer: { addr: me.addr, port: me.port, nat: me.nat } });
          return;
        }
        default: return fail('unknown');
      }
    };

    // Khung đầu tiên là hello.
    if (!UUID.test(first.id || '') || typeof first.pub !== 'string' || !validPub(first.pub)) return fail('bad_hello');
    const prior = known.get(first.id);
    if (prior && prior !== first.pub) return fail('id_taken');
    id = first.id;
    pubB64 = first.pub;
    natHint = ['eim', 'sym', 'unknown'].includes(first.nat) ? first.nat : 'unknown';
    nonce = crypto.randomBytes(32).toString('base64');
    send(sock, { t: 'challenge', nonce });
    reader.onFrame = handler;
    sock.on('close', () => {
      const cur = online.get(id);
      if (cur && cur.sock === sock) { online.delete(id); o.log('offline', id.slice(0, 8)); }
    });
  }

  function handleRelayJoin(sock, m, reader) {
    const fail = (reason) => { send(sock, { t: 'error', reason }); sock.end(); };
    const s = sessions.get(m.sid);
    if (!s || typeof m.id !== 'string') return fail('no_session');
    const side = m.id === s.a ? 'a' : m.id === s.b ? 'b' : null;
    if (!side || s.joined[side]) return fail('forbidden');
    const pub = known.get(m.id);
    if (!pub || typeof m.sig !== 'string' || !verify(pub, `WDS-RDV-RELAY-v1|${m.sid}|${m.id}`, m.sig)) return fail('bad_signature');
    s.joined[side] = sock;
    sock.release();
    sock.setTimeout(0); // chờ bên kia tới đâu thì do timer của phiên quyết định
    sock.on('close', () => endSession(m.sid, 'closed'));
    sock.on('error', () => {});
    const rest = reader.detach();
    s.rest = s.rest || {};
    s.rest[side] = rest;
    if (!(s.joined.a && s.joined.b)) return;
    clearTimeout(s.timer);
    // Đủ hai bên: báo sẵn sàng rồi chuyển tiếp byte thô hai chiều, có giới hạn lưu lượng và thời gian rỗi.
    const A = s.joined.a;
    const B = s.joined.b;
    let bytes = 0;
    const pump = (from, to) => {
      from.on('data', (d) => {
        bytes += d.length;
        if (bytes > o.relayMaxBytes) return endSession(m.sid, 'quota');
        if (!to.write(d)) { from.pause(); to.once('drain', () => from.resume()); }
      });
    };
    send(A, { t: 'relay_ready' });
    send(B, { t: 'relay_ready' });
    if (s.rest.a.length) B.write(s.rest.a);
    if (s.rest.b.length) A.write(s.rest.b);
    pump(A, B);
    pump(B, A);
    A.resume();
    B.resume();
    A.setTimeout(o.relayIdleMs, () => endSession(m.sid, 'idle'));
    B.setTimeout(o.relayIdleMs, () => endSession(m.sid, 'idle'));
    o.log('relay', m.sid.slice(0, 8), 'start');
  }

  const unauthPerIp = new Map();
  const server = tls.createServer({
    key: fs.readFileSync(path.join(o.dataDir, 'key.pem')),
    cert: fs.readFileSync(path.join(o.dataDir, 'cert.pem')),
    minVersion: 'TLSv1.2',
  }, (sock) => {
    sock.setNoDelay(true);
    sock.on('error', () => {});
    // Giới hạn kết nối chưa xác thực trên mỗi IP (chống chiếm chỗ) và cắt kết nối im lặng.
    const ip = stripV6(sock.remoteAddress);
    if ((unauthPerIp.get(ip) || 0) >= o.maxUnauthPerIp) return sock.destroy();
    unauthPerIp.set(ip, (unauthPerIp.get(ip) || 0) + 1);
    let counted = true;
    sock.release = () => {
      if (!counted) return;
      counted = false;
      const n = (unauthPerIp.get(ip) || 1) - 1;
      if (n <= 0) unauthPerIp.delete(ip); else unauthPerIp.set(ip, n);
    };
    sock.on('close', sock.release);
    sock.setTimeout(o.preAuthMs, () => sock.destroy());
    const reader = new FrameReader(sock, (m) => {
      reader.onFrame = () => {};
      if (m.t === 'hello') {
        handleControl(sock, m, reader);
        sock.setTimeout(90000, () => sock.destroy()); // điều khiển: ping mỗi 25 giây nên 90 giây im lặng là đã chết
      } else if (m.t === 'relay_join') {
        handleRelayJoin(sock, m, reader);
      } else {
        send(sock, { t: 'error', reason: 'protocol' });
        sock.end();
      }
    }, () => sock.destroy());
  });

  // STUN (RFC 5389) tối thiểu: chỉ Binding Request, trả XOR-MAPPED-ADDRESS IPv4.
  const udps = [];
  function startStun(port) {
    return new Promise((resolve) => {
      const u = dgram.createSocket('udp4');
      u.on('message', (msg, rinfo) => {
        if (msg.length < 20 || msg.readUInt16BE(0) !== 0x0001 || msg.readUInt32BE(4) !== 0x2112a442) return;
        if (msg.readUInt16BE(2) !== msg.length - 20) return;
        const res = Buffer.alloc(32);
        res.writeUInt16BE(0x0101, 0);
        res.writeUInt16BE(12, 2);
        msg.copy(res, 4, 4, 20); // cookie + transaction id
        res.writeUInt16BE(0x0020, 20);
        res.writeUInt16BE(8, 22);
        res.writeUInt8(0, 24);
        res.writeUInt8(1, 25);
        res.writeUInt16BE(rinfo.port ^ 0x2112, 26);
        const ip = rinfo.address.split('.').map(Number);
        const cookie = [0x21, 0x12, 0xa4, 0x42];
        for (let i = 0; i < 4; i++) res.writeUInt8(ip[i] ^ cookie[i], 28 + i);
        u.send(res, rinfo.port, rinfo.address);
      });
      u.on('error', (e) => o.log('stun error', e.message));
      u.bind(port, () => resolve(u));
      udps.push(u);
    });
  }

  server.maxConnections = o.maxConnections;

  return {
    server,
    known,
    online,
    sessions,
    async listen(port, stunPort) {
      await new Promise((r) => server.listen(port, r));
      const stun = [];
      if (stunPort !== undefined && stunPort !== null) {
        stun.push(await startStun(stunPort));
        stun.push(await startStun(stunPort === 0 ? 0 : stunPort + 1));
      }
      return { port: server.address().port, stunPorts: stun.map((u) => u.address().port) };
    },
    close() {
      for (const sid of [...sessions.keys()]) endSession(sid);
      for (const u of udps) try { u.close(); } catch (e) { /* đã đóng */ }
      for (const v of online.values()) v.sock.destroy();
      server.close();
    },
    fingerprint() {
      return new crypto.X509Certificate(fs.readFileSync(path.join(o.dataDir, 'cert.pem'))).fingerprint256.replace(/:/g, '').toLowerCase();
    },
  };
}

module.exports = { createRendezvous, send, FrameReader };

if (require.main === module) {
  const args = Object.fromEntries(process.argv.slice(2).map((a) => a.replace(/^--/, '').split('=')));
  const dataDir = args.data || './data';
  if (!fs.existsSync(path.join(dataDir, 'cert.pem'))) {
    console.error('Chưa có chứng chỉ. Chạy: ./gen-cert.sh ' + dataDir);
    process.exit(1);
  }
  const r = createRendezvous({
    dataDir,
    relayMaxBytes: args['relay-max-gb'] ? Number(args['relay-max-gb']) * 1024 ** 3 : undefined,
  });
  const port = Number(args.port || 7443);
  const stun = Number(args['stun-port'] || 3478);
  process.on('uncaughtException', (e) => console.error('uncaughtException (đã chặn):', e)); // lưới an toàn cuối
  r.listen(port, stun).then((p) => {
    console.log(`Rendezvous TLS :${p.port}  STUN UDP :${p.stunPorts.join(',')}`);
    console.log(`Dán vào app:  wdsr://<địa-chỉ-công-khai-của-máy-chủ>:${p.port}?fp=${r.fingerprint()}`);
  });
}
