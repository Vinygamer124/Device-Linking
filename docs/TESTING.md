# Performance, security and stability testing (Phase 8)

## 1. Automated suites
| Suite | Run | Actually run? |
|---|---|---|
| Rendezvous server: end-to-end functionality (9 groups) and security/load (8 groups) | `cd rendezvous-server && npm test` | **Yes**, in the authoring environment, all PASS |
| AES-GCM container (round-trip, modified/swapped/extra chunks, wrong key, resume), STUN parser, rendezvous config | `./gradlew testDebugUnitTest` | Not yet (Kotlin wasn't compiled there) |
| On-device BlobStore (real Room): permissions, hashing, path traversal, resume, writer replacement, delegation, claim, deep verify | `./gradlew connectedDebugAndroidTest` (one phone connected) | Not yet |
| Attacker on the LAN | `scripts/rogue-peer.py <ip> <port>` | Only the mechanism was self-tested against a fake server (`--selftest`); not yet run against a phone |

There are no automated tests yet for: TransferEngine, PairingManager, NAT hole punching, the UI, and Room migrations 1→5 (the
schema isn't exported). The last two are checked by hand (below). Database migration: install the Phase 4 build → upload a few
files → install this build over it → every file remains and each has exactly one copy on the "Location" screen.

### Real measurements so far (server, loopback, authoring environment)
- Fuzzing with 120 junk packets before authentication plus 13 abnormal messages after authentication: no crash (after fixing
  bug 1 in SECURITY.md; **before the fix it crashed immediately**).
- 20 concurrent relay sessions × 4 MiB: every hash matched; no leaked sessions or ghost online devices after closing; if one
  side dropped mid-way, the session closed for both.
- About 35–40 MiB/s total on loopback, but this figure is dominated by the test machine (two TLS layers in one Node process),
  so it is a lower bound for the harness, **not** the server's capacity. Measure real capacity with two external machines.

## 2. Performance (on real phones)
Tool: Settings → Performance diagnostics: (a) the device's encryption/hashing ceiling; (b) network throughput to a paired
device over the route in use. Real file transfer speed ≈ min(AES-GCM, SHA-256, network, receiver disk write).

Procedure: two phones on the same 5 GHz Wi-Fi, fully charged, battery saver off, screen on. Test files of 100 MB, 1 GB and
4 GB (random, incompressible). Record for each size: upload time, download time, average speed (Transfers tab), the earlier
Diagnostics numbers, and final PSS (`dumpsys meminfo`). Also compare LAN vs NAT hole punching vs relay (switch device B to
mobile data).

Targets (not yet measured; these are pass/fail criteria, not results):
- Upload ≥ 60% of the Diagnostics network figure (if much lower, the bottleneck is the receiving disk or encryption).
- RAM (PSS) during a 4 GB transfer does not grow with file size (streaming, not holding the file): under ~150 MB and flat.
- No OOM, no ANR (the UI still scrolls smoothly during two parallel transfers).
- Two parallel transfers are not more than half as slow as one.

Characteristic to know about, not a bug: **resume costs CPU proportional to what was already sent.** To hash continuously, the
upload re-reads the sent part (re-encrypts the beginning to get the container SHA-256, re-reads plaintext for the plaintext
SHA-256). Resuming at 4 GB can take tens of seconds to several minutes on a weak phone before new bytes go out. Measure it by
pausing a transfer at ~90%, pressing resume, and recording the time until the speed is non-zero.

## 3. Stability
Long runs: `scripts/soak-monitor.sh <serial> 240 > soak.csv` (RAM, threads, file descriptors, battery every minute).
Network chaos: `scripts/chaos-network.sh <serial> 15` while transferring a 1–4 GB file.

| # | Scenario | Pass when |
|---|---|---|
| S1 | 4-hour soak, Run in background on, 2 paired phones, one 100 MB file every 10 minutes | fds and threads flat (±10%); PSS not steadily growing; no crash; reasonable battery drain |
| S2 | 15 rounds of network chaos during a 2 GB transfer | every transfer ends Done; the downloaded file's SHA-256 matches the original |
| S3 | Kill the app (`am kill`) mid-way, reopen | the transfer resumes where it stopped; correct hash |
| S4 | Pull the battery / reboot the storage device mid-way (partial blob) | after it comes back: the transfer resumes or waits; an abandoned partial blob is cleaned up after 24 hours |
| S5 | Storage device is full | reports "The target device doesn't have enough space", doesn't damage other blobs |
| S6 | Two transfers of the same file (quick retry) | no corruption (the new writer replaces the old one), correct final hash |
| S7 | Toggle Wi-Fi off/on 20 times in a row | no crash, no connection leak (fds stable), the device returns online |
| S8 | Rotate the screen, minimize the app, change language during a transfer | the transfer is not interrupted |
| S9 | Android 8, 10, 13, 14, 15, one phone each | background running, notifications, permissions and transfers all work |
| S10 | Doze: screen off 30 minutes, not charging, Run in background on | A still sees B online and transfers continue. If not: record the brand/version and use the battery-optimization exemption list |
| S11 | Rendezvous down for 5 minutes during a relayed transfer | "Waiting to reconnect", resumes by itself when the server returns |

Useful diagnostics: `adb logcat -s TransferEngine PeerServer ConnectionSupervisor RendezvousClient`,
`adb shell dumpsys batterystats --charged com.wds.storage`, `adb shell dumpsys meminfo com.wds.storage`.

## 4. Reporting rules
For each run record: phone model, Android version, network, file size, time, speed, PSS and the hash result. Don't publish
any speed figure that wasn't measured on real devices.
