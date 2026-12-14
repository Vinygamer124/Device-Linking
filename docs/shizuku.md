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
