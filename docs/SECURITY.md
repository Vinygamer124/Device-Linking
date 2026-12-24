# Threat model and security review

Network layer: [Iroh](https://github.com/n0-computer/iroh) (QUIC/TLS 1.3). A device's identity is its Ed25519 key
(EndpointId); both sides of a connection are authenticated, and the relay only forwards encrypted bytes.

## Assets to protect
1. File contents (confidentiality). 2. File integrity. 3. Keys: per-file DEKs, the Keystore master key, the device identity
key. 4. Access to blobs on storage devices. 5. Storage space and battery of storage devices. 6. Metadata (file names, who
connects to whom).

## Attackers and mitigations
| Attacker | Mitigations | Residual risk |
|---|---|---|
| Stranger on the LAN or internet | Unpaired connections may only pair, and only while the pairing screen is open; paired status is re-checked on **every** request; connection limits and timeouts | Can still open a few connections (small CPU cost) |
| Man in the middle or rogue app during pairing | QR: peer key plus a 128-bit one-time secret (120 s, HMAC). PIN: commit-reveal, then each side's owner types the 6-digit code shown on the other phone | Guessing a code succeeds with probability 1/10^6 per try (3 tries, then 60 s lock). Someone who photographs the QR code can use it until it expires |
| Malicious paired device | Per-blob permissions; UUID-only blob names; total quota and an optional per-device limit | With no per-device limit set (the default) it can fill the whole quota |
| Malicious storage device | Data is AES-256-GCM encrypted before sending; keys never leave the owner's device; SHA-256 checks | Sees sizes and timing; can delete or withhold data |
| Relay operator or on-path observer | End-to-end QUIC encryption | Sees who connects to whom and byte counts; can deny service |
| Phone lost or stolen | Keys in the Android Keystore; optional app lock (screen-lock credential, also covers the system file picker); unpair from another phone | The app lock is a **UI lock**: the Keystore key is not bound to user authentication, so that background transfers keep working. Off by default. Widgets and notifications stay visible; 60 s grace after leaving the app |
| Other apps on the same phone | `allowBackup=false`, private storage. Exported components are limited to the launcher, the space-management screen (PIN), widget and boot receivers, and providers/receivers guarded by system permissions | Root or privileged malware is out of scope |
| Stolen `.wdskeys` key backup | PBKDF2-HMAC-SHA256 600,000 iterations, random salt, AES-GCM, passphrase of 12+ characters | Weak passphrases can be brute-forced offline |
| Anyone who can read the repository | Release signing key lives only in GitHub Actions secrets (`docs/signing.md`) | A key that was ever committed stays in Git history: purge or rotate |

## Abuse by someone close (stalkerware)
| Risk | Safeguard | Still possible |
|---|---|---|
| Someone borrows the unlocked phone and grants access | Every grant asks for the screen-lock credential | Someone who knows the screen lock code |
| Silent watching | No session while notifications are off; daily reminder of who has access | An owner who ignores notifications; muted channels other than location |
| Owner can't get the phone back | Power button releases the touch lock | Device admin / Shizuku features stay until the owner removes them |

This app must only be installed on phones you own, or with the informed consent of the person who uses them.

## Fixed issues
1. PIN pairing accepted any peer that computed the code itself (the code is derived from values the peer already has).
   The host owner now has to type a second code shown on the other phone. Test: `PairingManagerTest`.
2. Two writers on the same blob could overwrite each other; a new writer now replaces the old one.
3. Pairing screens could be captured; they now use `FLAG_SECURE`.

## Behaviours to know about (not bugs, locked in by tests)
- Truncating a container exactly at a chunk boundary does **not** make the decoder throw. It is stopped by checking that
  received bytes == `blobSize` and the plaintext SHA-256 in `TransferEngine` (both are required).
  `AesGcmCodecTest.truncationYieldsShortOutput…` documents this.
- A storage device can't verify plaintext: it only verifies the container's SHA-256. Only the owner can detect wrong content
  (GCM + plaintext SHA-256).

## Recommendations not yet implemented
- StrongBox, and optionally binding the master key to user authentication.
- Per-IP pairing rate limits; identity key rotation.
- Independent penetration test and cryptography review before trusting it with truly sensitive data.

## Review checklist (on real devices)
- [ ] Pair by PIN and by QR; a wrong or cancelled code is refused.
- [ ] With a per-device limit set, an upload beyond it fails with a clear message.
- [ ] With app lock on: cold start, return after 60 s and the system file picker all require unlocking.
- [ ] `adb shell run-as com.wds.storage ls -R files/` shows no original file names.
- [ ] Change one byte of a blob: the download reports a decryption error.
- [ ] `adb logcat -d | grep -iE "dek|secret|passphrase"` shows no keys.
- [ ] Unpair on A: B stops serving A at the next request.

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
