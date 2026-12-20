# Device Linking

Device Linking pairs your Android phones into one private, encrypted storage pool. Store files on any paired phone,
copy or move them between phones, message between devices, see another phone's location, and view and control another
phone's screen, over your LAN, USB, or across networks.

(Formerly: Liên Kết Thiết Bị, Ổ Rời, Wireless Distributed Storage.) Package: `com.wds.storage`. minSdk 26, targetSdk 35.

## Language

The app is available in **English (default)** and **Vietnamese**. Change it in Settings → Language, or on Android 13+
in the system's per-app language settings. All user-visible text lives in `app/src/main/res/values/strings.xml`
(English) and `app/src/main/res/values-vi/strings.xml` (Vietnamese) and is read through `Loc.t(R.string.…)`
(`app/src/main/java/com/wds/storage/Loc.kt`). To add a language, add a `values-xx/strings.xml`, list the language in
`Loc.LANGUAGES` and `res/xml/locales_config.xml`.

## Features

- **Distributed, encrypted storage.** Each file is encrypted on the owner's phone with AES-256-GCM using its own key and
  stored as an opaque blob on the chosen device. A file can have several copies on several devices; copy, move, deep-check
  and delete copies from the Files tab. Downloads come from any online copy.
- **Pairing.** By QR code (works across networks) or by 6-digit PIN on the same LAN. Pairing uses a one-time secret and a
  commit–reveal exchange so a man in the middle can't guess the code.
- **Connectivity.** LAN (mDNS), USB tethering, direct internet connections through NAT hole punching, and a public relay
  fallback, all through [Iroh](https://github.com/n0-computer/iroh) 1.5.0 (QUIC). The relay only forwards end-to-end
  encrypted bytes.
- **Background operation.** A foreground service keeps connections alive and resumes interrupted transfers when a device
  comes back online (Settings → "Enable unrestricted" makes this one tap).
- **Messaging** between paired devices, with delivery when the other device comes online.
- **Remote screen view and control**, touch lock, screen-off and speaker mute (see below).
- **Location sharing** that you switch on per device, shown on a map.
- **Android file picker integration:** Device Linking appears as a source in the system file picker (read-only).
- **Home screen widgets:** storage, devices, battery, network, speed, quick actions, file types, recent files.
- **Update check** against GitHub Releases (see `docs/updates.md`).

## Architecture

- `iroh-bridge/` (Rust, `libwds_iroh.so`): a **blocking** JNI bridge around Iroh: start the endpoint, accept/dial
  connections, open bidirectional streams, read/write. The tokio runtime lives inside the library; Kotlin calls it from IO
  threads.
- `iroh/IrohNative.kt` (JNI declarations), `IrohLink.kt` (streams ↔ InputStream/OutputStream), `IrohNode.kt` (the single
  endpoint: listen + dial + relay state).
- `PeerConnection` wraps `IrohLink`. The wire protocol is JSON messages plus binary frames.
- `TlsIdentity` (name kept for history): the device identity is the Iroh Ed25519 key, stored encrypted with the Android
  Keystore. The device `fingerprint` is its **EndpointId** (64 hex characters) and is used in the database, QR codes, PINs
  and blob permissions.
- `PeerDialer`: one Iroh dial combines LAN/USB address hints, lookup by EndpointId, NAT hole punching and relay. The route
  shown is LAN / USB / NAT hole punching / relay.
- mDNS (NSD) advertises an `eid` attribute (EndpointId) so PIN pairing works on the LAN; the advertised port is Iroh's
  **UDP** port.
- Storage: `storage/` (AES-GCM container, blob store, key vault, key backup), `transfer/` (transfer engine, blob endpoint,
  replication), `docs/WdsDocumentsProvider` (file picker), `remote/` (screen capture, H.264 encode/decode, audio,
  accessibility touch injection), `priv/` (optional Shizuku layer), `update/` (GitHub update check).
- `rendezvous-server/` is **no longer used** (it belonged to the pre-Iroh network layer) and can be deleted.

## Build

CI (`.github/workflows/build-apk.yml`) installs Rust and `cargo-ndk`, builds `libwds_iroh.so` for arm64-v8a, armeabi-v7a
and x86_64 into `app/src/main/jniLibs/`, runs `gradle :app:assembleRelease`, and publishes a GitHub Release tagged
`build-<run number>` with the APK attached. The run number is also the APK's `versionCode`.

Manual build:

```sh
cd iroh-bridge && cargo ndk -t arm64-v8a -o ../app/src/main/jniLibs build --release
cd .. && gradle :app:assembleRelease
```

Unit tests: `gradle testDebugUnitTest`. Instrumented tests (one phone connected): `gradle connectedDebugAndroidTest`.
See `docs/TESTING.md`.

**Signing.** Every build is signed with one fixed key so a new APK installs over the old one; the `applicationId` stays
`com.wds.storage`. The key is **not in the repository**: CI reads it from GitHub Actions secrets (`KEYSTORE_BASE64`,
`KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) and the build fails if they are missing. Setup and local builds:
`docs/signing.md`. If the signature ever differs, Android asks you to uninstall first: export a key backup beforehand,
because uninstalling deletes the encryption keys.

## Updates

The app asks the GitHub Releases API for the latest release and compares the tag `build-N` with its own `versionCode`
(tags like `v1.4` are compared with `versionName`). It checks about once an hour in the background, whenever the app is
opened (at most every 10 minutes), and on demand with Settings → Updates → "Check now", which also shows the installed
version and the latest release tag. Details and troubleshooting: `docs/updates.md`.

## Using remote control

On the device being controlled (B): Settings → "Remote control":

1. Turn on the accessibility service "Remote control" (Android 13+, app installed outside a store: App info → ⋮ → "Allow
   restricted settings").
2. Turn on screen recording and choose to share the entire screen (Android 14+: you must turn it on again after each stop).
3. Switch on device A in the allowed list. Nobody is allowed by default, and unpairing a device revokes the permission.

On the controlling device (A): Devices → pick B (online) → Control. A's Back button opens/closes the toolbar (Back, Home,
Recents, Notifications, type text, backspace, exit). Optional extras: video quality (Auto / Low / Balanced / High / Very
sharp), Motion Blur, audio, touch lock, remote screen-off and wireframe mode (no screen recording, only the layout of
on-screen elements). Optional Shizuku support gives smoother multi-touch (`docs/shizuku.md`).

Design notes:

- `remote/RemoteControlHost` (B) only serves when the caller is on the allow list, the screen is being recorded (or
  wireframe mode is on) and accessibility (or Shizuku touch) is available. One controller at a time; turning sharing off,
  revoking permission or disabling accessibility ends the session immediately.
- Video is hardware H.264 (`MediaCodec` fed through a Surface), decoded in hardware on the viewer and drawn to a
  `SurfaceView`. The sender measures real network delay from the viewer's acknowledgements and lowers or raises the
  bitrate automatically.
- Audio is captured with `AudioPlaybackCapture` (Android 10+, needs the Record audio permission), AAC-LC 96 kbps.
- A persistent notification names the controlling device and has a Stop button. Protocol: `remote/RemoteProtocol.kt`.

Known limits: a single finger on the default accessibility path; no unlocking or waking the controlled device; screens
that block capture (banking apps, some password fields) appear black; an accessibility service killed by the vendor's
battery saver must be turned on again; accessibility and screen-recording consent can only be given on the controlled
device itself.

## Bluetooth side link (remote control)

Wi-Fi is not always stable, so remote control can keep a second link over Bluetooth **in parallel** with the Wi-Fi/Iroh session.

- **Enable:** Settings → "Bluetooth backup for screen sharing" on **both** phones, and pair the two phones once in Android's Bluetooth settings (that is how they find each other's address without scanning or location permission). Needs the `BLUETOOTH_CONNECT` permission on Android 12+.
- **How it behaves:** Wi-Fi is always the primary path. Both sides exchange a tiny heartbeat on both paths. If the controlled device hears nothing from Wi-Fi for 1.5 s it switches the video to Bluetooth (640 px, ~15 fps, 120–450 kbit/s, audio paused) and the viewer's touches/keys also go over Bluetooth. After Wi-Fi has been healthy for 4 s the stream returns to Wi-Fi at the quality you chose. The session ends only if **neither** path delivers anything for 20 s.
- **Realistic expectations:** classic Bluetooth carries roughly 1–2 Mbit/s in practice, so this is a *lifeline* (you keep seeing and controlling the screen during a Wi-Fi hiccup), not a replacement for Wi-Fi quality. Games and video will look rough on Bluetooth.
- **Security:** the Bluetooth socket is opened without the system pairing dialog and is treated as untrusted. The controlled device creates a random one-time RFCOMM UUID and a 32-byte key and returns them only inside the authenticated `rc_ok` reply (so only a paired, allowed device that just passed the normal remote-control checks gets them). Every Bluetooth frame is AES-256-GCM sealed with direction-separated, strictly increasing nonces (`BtFrameCodec`). The Bluetooth link is only offered for the screen-video mode, never for the wireframe mode.
- **Limits:** the session must first be opened over Wi-Fi (that is where the key is exchanged); if Wi-Fi is down at start, the usual retry applies. Bluetooth is not re-established if it drops mid-session (the session simply continues on Wi-Fi).

## Messaging

Messages travel over the same authenticated connection as file transfers. If the other device is offline a message stays
"Waiting to send" and is delivered when it comes online; each message has its own id, so a retry never shows twice.
Protocol: `{"t":"msg","id","text","ts"}` → `{"t":"msg_ok"}`. Both devices need a version that supports messages.

## Background running

`StorageService` is a foreground service of type `connectedDevice`. It runs while "Run in background" is on or any
transfer is running/queued/waiting. `ConnectionSupervisor` re-registers mDNS and reconnects when the network changes,
retries offline devices with backoff (10 s → 5 min) and checks online ones every 60 s. Network failures during a transfer
put it in "Waiting to reconnect" (up to 24 hours) instead of failing it. `BootReceiver` restarts the service after a
reboot. Vendor battery savers (Xiaomi, Oppo, Vivo, Huawei, Samsung…) may still kill the service; allow unrestricted
background use for the app.

## Security

See `docs/SECURITY.md` for the threat model and review checklist. In short: files are encrypted with per-file AES-256-GCM
keys that never leave the owner's device; mutual authentication pins each peer's key; the relay sees only metadata; remote
control needs explicit per-device consent on the controlled phone. The signing key is kept in GitHub Actions secrets, not in
the repository (`docs/signing.md`).

## Testing

`docs/TESTING.md` describes the automated suites, the performance procedure, and 11 stability scenarios. Helper scripts:
`scripts/soak-monitor.sh`, `scripts/chaos-network.sh`, `scripts/rogue-peer.py`. In the app: Settings → Performance
diagnostics measures AES-GCM/SHA-256 speed and network throughput to a paired device.

## Home screen widgets

Long-press the home screen → Widgets → Device Linking. **Storage** (2x2) shows used space for this device and online
devices; **Devices** (4x2, resizable) lists devices with online dot, name, free space and battery. More widgets can be
added from Settings. Data refreshes when device info changes (at most every 3 seconds) and every 30 minutes.
Source: `widget/WdsWidgets.kt`.

## History

Highlights by release; see `CHANGELOG.md` for the short list.

- **1.3:** messaging, file-picker integration, video black-screen fixes, new device cards, touch lock, host speaker mute,
  lower video/audio latency, GitHub update check.
- **1.2:** hardware H.264 remote video, quality selector, audio streaming, adaptive latency handling.
- **1.1:** rename to Device Linking, simpler UI, one-tap "Enable unrestricted", more reliable online detection, multi-file
  upload, remote control by touch.
- **Iroh integration:** the old TLS/TCP + rendezvous server + STUN + hand-written NAT traversal were replaced by Iroh.
  Every device had to be paired again because identity changed from a TLS certificate to an EndpointId; blobs already
  stored were handed over automatically when the same device was paired again.
- **Earlier phases:** distributed replicas and checks, background service and reconnection, cross-network connectivity,
  performance/security/stability testing.
