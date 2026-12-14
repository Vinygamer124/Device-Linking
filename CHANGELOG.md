# Changelog

## Unreleased
- The app is now available in English (default) and Vietnamese; choose it in Settings → Language.
- Update check: runs about hourly (was every 6 hours) and when the app is opened; "Check now" shows the installed version and
  the latest release tag; the request bypasses HTTP caches.
- README and documentation rewritten in English.
- Release signing key moved out of the repository into GitHub Actions secrets (see docs/signing.md).

## 1.3.1
- Device card: a normal screen-off switch (locks the device) through accessibility, no Shizuku needed; Shizuku is only the fallback.
- Map: dropped the CARTO basemap (requires an API key); now Esri Street (light), inverted OSM (dark), Esri satellite.
- Chat: fixed the input box being pushed to the middle of the screen when the keyboard opens on some devices (adjustResize).
- Since 1.3: new device cards, touch lock, host speaker mute, lower video/audio latency, GitHub update check.
