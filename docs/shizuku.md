# Shizuku: touch (step 1) and screen off (step 2)

An **optional** privileged layer on the device being controlled. Accessibility and MediaProjection remain the default path.

## What changes
- `priv/PrivService` runs in a shell-uid process started by Shizuku (UserService). It injects real multi-finger
  `MotionEvent`s and BACK/HOME/APP_SWITCH keys through the hidden InputManager (the same way scrcpy and `adb shell input` do).
- `priv/ShizukuGate` tracks the state (not installed / not running / not granted / ready) and binds the service.
- `RemoteControlHost` prefers the Shizuku path for `touch` and `key`; on error or when unavailable it falls back to
  `RemoteAccessibilityService`. Text (`text`) and the wireframe tree still use accessibility.
- The "Allow remote control" screen has an extra "Advanced: Shizuku (optional)" card.

## Consent
- The `SettingsStore.privTouch` switch is OFF by default and can only be changed from the UI on this very device. No
  protocol message can turn it on.
- `ShizukuGate.input()` checks the switch on EVERY event: turning it off cuts access immediately; `unbind()` always sends
  `cancelAll()` first.
- The device must still be in `remoteAllowed` and screen recording must be running; the notification and vibration when a
  device connects are unchanged.
- Without accessibility, the floating red label (drawn by the accessibility service) does not appear; the notification
  still does.

## To verify on real devices
- `PrivService.probe()` returns 0 on Android 8 → 16 (InputManagerGlobal from Android 14).
- The app_process process is not blocked by hidden-API restrictions (as with scrcpy). If a device blocks it, `probe()`
  returns 1–3 and the UI shows the error.
- Rotating the screen mid-session: the size is re-read each time the first finger goes down.
- Stopping Shizuku mid-session: the host falls back to accessibility on the next event.

## Screen off (step 2)
- The controller taps the "Other device's screen" tile (Video & audio group) → sends `{"t":"screen","off":true|false}`.
- The controlled device only turns the screen off when its own `privScreenOff` switch is on and Shizuku is ready; otherwise
  it replies `screen:denied`. The result comes back in the `PKT_NOTE` packet (`screen:off|on|denied|error`), queued in
  `RemoteControlHost.notes` because only the writer thread may write to the socket.
- `PrivService.setScreenOff` calls `SurfaceControl.setDisplayPowerMode` (Android 10–13) or `DisplayControl` loaded from
  `/system/framework/services.jar` (Android 14+), the way scrcpy `--turn-screen-off` does. The device stays awake, so it does
  not lock.
- Safety: holds a `SCREEN_DIM_WAKE_LOCK` while off; vibrates once; a **15-second lease** (the app renews it every 5 seconds;
  when it expires the service turns the screen back on); it also turns the screen on when the session ends (`finally` in
  `serve()`), when the service is destroyed (`destroy()`), when the switch is turned off, and when Shizuku dies. The last
  resort is the power button. If the shell process is killed abruptly nothing can turn the screen on except the power button.
- Screen-recording mode only; wireframe mode ignores this command.

## Still to verify on real devices (step 2)
- Whether the recorded picture freezes while the physical screen is off (MediaProjection differs from scrcpy's own
  VirtualDisplay).
- Android 14/15/16: loading `DisplayControl` may differ by vendor (scrcpy has an exception for Honor on Android 14).
- The screen timeout still does not put the device to sleep thanks to the wake lock.

## Not done
Recording without the consent dialog (VirtualDisplay through a Surface), and REMOTE_SUBMIX audio.

## Physical touch lock (prevents ghost touches)
A separate switch, "Allow permitted devices to lock this device's physical touch" (Remote control → Advanced: Shizuku), off
by default. When the controller taps "Touch lock", `PrivService` opens the touch devices in `/dev/input` (found in
`/proc/bus/input/devices`, devices with INPUT_PROP_DIRECT) and takes exclusive access with `ioctl(EVIOCGRAB)`: the system no
longer receives real touches, while touches injected by the app (`InputManager.injectInputEvent`, which doesn't go through
`/dev/input`) still work. Unlocking = closing the file descriptors. Safety: it unlocks when the session ends; it unlocks if
the heartbeat is lost for 20 seconds; if the service process dies the kernel releases the grab. Error codes: 7 no touchscreen
found, 8 ioctl blocked/SELinux, 9 couldn't open `/dev/input`. **Not yet tried on real devices**: if a ROM returns code 8,
report the device model and Android version.

## Auto-recording without the system prompt, and smart pause (step 4)
**Problem.** Recording used to start from the consent dialog and keep running (encoder + virtual display + wake locks) all
night, whether or not anyone was watching, which heats the phone.

**Auto-recording.** A fourth switch, "Record the screen automatically only while a permitted device is controlling this one",
off by default and changeable only on this device. When a permitted device opens remote control and no recording is running,
`RemoteControlHost` creates a `ScreenCapture` whose source is `ShizukuMirrorSource`: `PrivService` (shell uid) creates the
virtual display that mirrors the main screen, the way scrcpy does, so there is **no MediaProjection consent dialog**.
The app keeps its own hardware H.264 encoder and passes the encoder's input `Surface` over Binder (`startMirror` /
`updateMirror` / `stopMirror`). The recording exists only for the session: `serve()`'s `finally` stops it and releases the
wake locks. Transparency is unchanged: ongoing notification, heads-up alert and vibration when a device connects, red label
from the accessibility service, and a Stop button.
- Mirror creation: `DisplayManager.createVirtualDisplay(name, w, h, displayIdToMirror, surface)` (hidden, with a minimal
  `com.android.shell` Context) on Android 14+ first, `SurfaceControl.createDisplay` first on Android <= 13; the other is the fallback.
  Error codes: 10 = no way worked, 11 = bad arguments, 12 = no mirror to update.
- Safety: a 15-second lease (the app renews every 5 s); if the app dies the mirror stops by itself. Turning the switch off is
  checked on every heartbeat and ends the recording. `PrivService.destroy()` stops the mirror.
- Audio is not available in this mode (it needs a MediaProjection); video only.

**Smart pause** (`CapturePolicy`, applies to manual recording too). Setting "Auto-pause recording after ...": 30 s, 1 / 2 / 5 / 10 min or never (default 1 min).
- No touch/key/text from the controller for that long -> pause: the encoder and the virtual display output are released
  (auto mode: the whole mirror and the wake/Wi-Fi locks), the TLS connection stays up and pings continue.
- Screen turned off remotely -> the wait drops to 15 s. Device really asleep (normal screen-off) -> pause after 3 s, and
  resume by itself when it wakes. The controller can also wake it (the "screen on" tile now wakes a sleeping device).
- The next touch/key/text, or the viewer re-attaching its surface (`idr`), resumes recording; the controller shows a toast
  when it pauses. The last frame stays on the viewer.
- When the session ends, a manual recording is paused (no one is watching) instead of encoding for nobody.

## Still to verify on real devices (step 4)
- `startMirror` on Android 10-16 and on vendors that restrict `SurfaceControl`/`DisplayManager` for shell (report model + code).
- Resume latency after a pause (new encoder + virtual display); rotation while paused.
- Wi-Fi power-save latency for the first touch after the Wi-Fi lock was released during a pause.
