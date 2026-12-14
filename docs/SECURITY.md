# Threat model and security review (Phase 8)

> Note: this review was written for the earlier TLS/rendezvous network layer. Device identity is now an Iroh Ed25519 key
> (EndpointId) and transport is QUIC/TLS 1.3 through Iroh; the same principles apply (mutual authentication, per-peer pinning,
> end-to-end AES-GCM inside the transport), but terms like "TLS certificate fingerprint" now mean the EndpointId.

## Assets to protect
1. File contents (confidentiality). 2. File integrity (no silent modification). 3. Keys: per-file DEKs, the Keystore master
key, the device identity key. 4. Access to blobs on storage devices. 5. Storage space and battery of storage devices (abuse
resistance). 6. Metadata (file names, who connects to whom).

## Attackers and mitigations
| Attacker | Existing mitigations | Residual risk |
|---|---|---|
| Stranger on the LAN / public Wi-Fi | Mutual TLS; the server only serves peers whose fingerprint is paired, re-checked on **every** request; unpaired connections may only pair; limits of 16 handshakes and 48 concurrent connections; 20 s handshake and 60 s idle timeouts; frames ≤ 64 KiB | A stranger can still open a few handshake connections (small CPU cost); no per-IP brute-force protection at the TCP layer |
| Man in the middle during pairing | QR: the code carries the certificate fingerprint plus a 128-bit one-time secret, TTL 120 s, HMAC. PIN: commit–reveal plus number matching, so a MITM can't predict the code | Scanning the QR in front of a stranger exposes the secret for 120 s; the pairing screen blocks screenshots/recording (FLAG_SECURE) |
| Malicious paired device | Per-blob permissions (owner only; delegation allows stat + write of a single blob and expires); blobs are addressed by UUID only (no path traversal); reserved space is bounded by the quota | It can use up the whole quota you grant and fill the storage device's disk; no per-peer quota yet |
| Malicious / compromised storage device | Data is AES-256-GCM encrypted before sending; keys never leave the owner's device; modified, swapped or extra chunks are detected by GCM; two-level SHA-256 | It sees blob sizes and timing; it can delete or refuse to return data (no redundancy if there is only one copy) |
| Rendezvous server operator / on-path observer | Pinned TLS to the server; pinned mutual TLS between the two phones inside the relay/hole-punched channel; AES-GCM inside that | Sees metadata: IDs, IPs, who connects to whom, byte counts. Can deny service. First sight of an ID is TOFU |
| Owner's phone lost or stolen | Keys live in the Android Keystore (non-exportable); DEKs are wrapped; the device can be unpaired from another phone; blob ownership can be reclaimed with a key backup to retire the old identity | The Keystore key is **not** bound to the screen lock/biometrics: anyone who can open the phone and the app can download files. StrongBox/`setUserAuthenticationRequired` not used yet |
| Other apps on the same phone | `allowBackup=false`, data in the app's private area, no exported components (except BootReceiver, which only accepts BOOT_COMPLETED) | Rooted devices or privileged malware are out of scope |
| Stolen `.wdskeys` key backup | PBKDF2-HMAC-SHA256 600,000 iterations, random salt, AES-GCM, passphrase ≥ 12 characters | A weak passphrase can be brute-forced offline; there is no way to recover a forgotten passphrase |
| Anyone who can read this repository | The release signing key is not in the repository: it lives in GitHub Actions secrets (`docs/signing.md`) | If the key was ever committed, it stays in the Git history. Anyone who can still read that history can sign APKs as this app; purge the history or rotate the key if the repository was public |

## Bugs found and fixed in Phase 8
1. **The rendezvous server crashed on one unauthenticated packet.** A JSON frame of `null` (or a number or array) caused an
   uncaught `TypeError` in the read loop and took down the whole process. Found with `test/security-load.test.js`. Fix: accept
   only plain JSON objects, wrap each connection's handling in try/catch, add an `uncaughtException` safety net.
2. **Two writers on the same blob at once** (the owner retrying while the old connection was still hanging): they could cut
   into and overwrite each other. The hash caught it but ruined the whole transfer. Fix: one writer per blob, a new writer
   replaces the old one (`superseded`). Test: `newWriterSupersedesOldWriter`.
3. No connection limits: added handshake/concurrency limits in the app; per-IP unauthenticated limits, total connections and
   timeouts on the server.
4. The QR/PIN screens could be captured: added `FLAG_SECURE`.

## Behaviours to know about (not bugs, locked in by tests)
- Truncating a container exactly at a chunk boundary does **not** make the decoder throw. It is stopped by checking that
  received bytes == `blobSize` and the plaintext SHA-256 in `TransferEngine` (both are required).
  `AesGcmCodecTest.truncationYieldsShortOutput…` documents this.
- A storage device can't verify plaintext: it only verifies the container's SHA-256. Only the owner can detect wrong content
  (GCM + plaintext SHA-256).

## Recommendations not yet implemented
- Turn on StrongBox when available, and optionally bind the master key to user authentication (trade-off: no decryption in
  the background while locked).
- Per-peer storage quotas; per-IP pairing rate limits.
- Identity key rotation/revocation (today: unpair, then pair again).
- Independent penetration testing and a third-party cryptography review before using it for truly sensitive data.

## Review checklist (tick when tested on real devices)
- [ ] `scripts/rogue-peer.py <ip> <port>`: PASS, the app doesn't crash, no blob/space is reserved.
- [ ] Stand up a fake TLS server with a different certificate and intercept traffic to a paired device (DNS/ARP or a separate
      hotspot): the app **refuses** (certificate mismatch) and sends no data bytes.
- [ ] `adb shell run-as com.wds.storage ls -R files/` shows no original file names; blobs are UUIDs.
- [ ] Open a `.blob` with `xxd`: a 32-byte header followed by random-looking data.
- [ ] Change one byte of a blob: the download reports a decryption error and returns no wrong data.
- [ ] `adb logcat -d | grep -iE "dek|secret|passphrase|sha256:"` shows no keys or secrets.
- [ ] Pairing screen: a screenshot is black/blocked; Recents is blank.
- [ ] Unpair on A: B stops serving A (`not_paired`) at the very next request.

## Remote control (Phase 9)
- New risk: a paired device that could only store opaque blobs can now see and tap the whole screen. So pairing does **not**
  grant this permission: the owner must switch on each device individually (a list keyed by device fingerprint, empty by
  default).
- Hard requirements: the owner turns on accessibility and accepts the system screen-recording dialog themselves; there is no
  way to enable either remotely.
- A persistent notification names the controlling device and has a Stop button; one controller at a time; revoking
  permission or turning sharing off disconnects immediately.
- There is no per-session confirmation on device B yet (B may be unattended). If needed, add an "Allow A to control?" dialog
  in `RemoteControlHost.serve`.
- Frames travel inside the same mutually authenticated, pinned connection as any other request; the relay sees only
  ciphertext.
