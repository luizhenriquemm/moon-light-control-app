# Session log

## 2026-11-16 — Handoff from the server repository
- Project defined in the MoonLightControl server repo (docs/android-app-handoff): goals, screens, host
  model, server facts, WebView checklist, milestones. Nothing built yet.
- Bridge protocol 1 added to the brief (§6) and implemented on the server side the same day: the app
  only needs its half (inject `MoonLightApp`, answer `ready` with `hello`, act on `logout`/`switchHost`).

## 2026-11-16 — Open questions answered
- User answered BRIEF §9: name MoonLightControl; APK sideload then Google Play; phones too and iOS as a
  future target; discovery in v1; auto-resume of the last host when reachable (replaces default host);
  minimum API 26. Recorded in DECISIONS.md; BRIEF §2, §3, §8, §9 updated.
- Then decided: stack option A (KMP shared logic + Compose on Android); icon = white crescent on black.
- Pending before milestone 1: local-network permission
  rules. Dev environment: JDK 17 found; Android SDK and adb not installed.

## 2026-11-17 — Dev environment + milestone 1 (skeleton)
- Installed Android Studio (user ran the installer; winget's silent install from Claude's shell did
  nothing — the elevation prompt never reached the user). SDK at `%LOCALAPPDATA%\Android\Sdk`
  (platform 37, build-tools 36, adb, emulator AVD `Medium_Phone_API_37.0`). User env vars set:
  `ANDROID_HOME`, `JAVA_HOME` = Android Studio's JBR (JDK 25), `platform-tools` on PATH.
- Built milestone 1: `:shared` (`ServerAddress.parse` + 17 tests) and `:androidApp` (connect screen,
  WebView console, local-network permission flow, adaptive icon white crescent on black, en + pt-BR
  strings, network security config with cleartext, renderer-crash recovery).
- Checks: `./gradlew lint test` green (0 lint issues, 18 unit tests); `connectedAndroidTest` green on
  the API 37 emulator (4 Compose UI tests). Manually on the emulator: icon/splash, invalid-address
  error, Android 17 permission prompt and the "denied" explanation.
- Not yet tested: the real tablet (USB debugging not enabled yet) and a real MoonLightControl server.
- Later the same day: tablet attached over USB (SM-X520, Android 16 / API 36, Samsung ADB driver OK);
  4 UI tests green on it; app installed. Test server running on the user's PC at 10.1.1.200:8080
  (version 4b9dade), reachable from the tablet (10.1.1.202) through the Windows firewall.
- First run against the real server: faders, scenes and fixtures views were empty/collapsed. Cause
  (found with WebView remote debugging over adb): the WebView had AndroidView's default WRAP_CONTENT
  layout params, so CSS `100vh` was 0. Fixed with MATCH_PARENT; regression test
  `ConsoleScreenTest.viewportHeightUnitsAreNotZero` (verified to fail without the fix). Faders view
  confirmed on the tablet (WebView 157).
- Recent servers (user request): start screen lists the last 5 servers that loaded successfully;
  tap = open, × = remove. `shared`: `RecentServers` (MRU logic + JSON codec, 10 tests),
  `ServerAddress.label/fromParts`; app: `RecentServersStore` (DataStore), `ConsoleScreen.onLoaded`
  (main frame finished without error). Login persistence verified: `mlc_login` is a 30-day persistent
  cookie and the WebView keeps it — no server change. 15 device tests green on the tablet.
- Found: `connectedAndroidTest` uninstalled the app at the end, wiping the tablet's login; now kept.
- App label changed to "Moon Light Control" (with spaces), user request.
- Discovery (user request, milestone 4 done early): "Find servers" on the start screen. `shared`:
  `Discovery` (candidate hosts, scan range, parallel scan, health parsing; 12 tests); app:
  `ServerDiscovery` + `httpHealthProbe` (tested against a loopback HTTP server on the device),
  discovery section with progress / none / no-network states. On the tablet the scan of 10.1.1.0/24
  found 10.1.1.200 (version 4b9dade) in a few seconds. Totals: 44 unit tests, 25 device tests, lint clean.
- Package id changed to `br.com.moonaudio.moonlightcontrol` (user owns moonaudio.com.br; publishing as an
  individual). Old app uninstalled from the tablet, new one installed; 44 unit + 25 device tests green.
- Milestone 3 built: full screen, keep-awake, error view, export (SAF + pinned TLS) / import (SAF),
  self-signed HTTPS trust on first use, app bridge. `shared`: `AppBridge`, `DownloadFileName`,
  `TrustedCertificates` (+18 tests). Device tests use a loopback HTTP/HTTPS `TestServer` with two
  test certificates (androidTest assets). Found by tests: a refused certificate of another origin left
  a blank page (now the error view). 62 unit + 42 device tests green, lint clean. On the tablet with the
  real server: full screen (viewport 1536×960), wake lock held, bridge injected, web "Change server"
  returns to the start screen.
- Release prep: R8 release build (1.4 MB, smoke-tested on the tablet), signing from the user's upload
  key (`tools/create-upload-key.ps1`, run by the user), debug build renamed `.debug` (side by side),
  LICENSE, About dialog, store icon + feature graphic, pt-BR/en listing, privacy policy. 62 unit +
  43 device tests green, lint clean. Checklist: docs/RELEASE.md.
- User created the upload key; release 0.1.0 (versionCode 1) built as signed AAB + APK (signature
  verified: CN=Moon Light Control, O=Moon Audio, C=BR), signed APK installed on the tablet (replacing
  the debug-key test copy). Contact e-mail filled in; App access text written. The server repository
  is still private (404) although the App access text points to it — asked the user.
- Store screenshots taken: 6 on the real tablet (start screen, faders, scenes, fixtures, shows,
  universes — sidebar navigation only, no lighting changes; blackout left as the user had it) and 2
  on the phone emulator (start screen with 10.0.2.2 found, console login), saved in
  docs/store/screenshots/. Privacy policy live at moonaudio.com.br/moonlightcontrol/privacidade.html.

## 2026-11-25 — Port 23232
- Server default port moved to 23232 (server repo). App: default port + discovery 23232, strings,
  tests (+1: old `:8080` still accepted), store texts, privacy policy. Release 0.2.0 (versionCode 2)
  bundle built and signed; 63 unit tests, 43 device tests (API 37 emulator; tablet not attached), lint
  clean. Not tested live: the PC server was off. To do by the user: upload the new .aab, republish
  the privacy policy.

## 2026-12-22 — HTTPS by default on the server (0.3.0)
- Server builds from 2026-12-21 use HTTPS by default (307 from http, self-signed certificate kept
  across restarts, fingerprint shown by `tls status`). App adapted: `ServerProbe` (shared, 18 tests),
  `HealthClient` (probe transport, permissive TLS private to the health request), discovery/typed/
  recent servers use it, console switches http→https on redirect, label shows only `http://`, calm
  first-use dialog, certificate sets per origin with migration of the stored file, downloads pinned to
  the page's current certificate.
- Tests: 91 unit, 54 device (API 37 emulator; tablet not attached) incl. a dual HTTP/HTTPS test server
  on one port (first-byte sniffing, like the real server); lint clean. Release 0.3.0 (versionCode 3)
  bundle built and signed. Real-tablet check with the user still to do (see OPEN_QUESTIONS).

## 2026-12-22 — MIDI controllers, part A (0.4.0)
- Feature `"midi"` in the bridge: `midiStart`/`midiStop` → `midiPorts`/`midi`. Shared: framer, port
  names, session, outbox (+46 tests). Android: `AndroidMidiSource`, `MidiBridge`, console wiring (new page,
  leaving, renderer gone = stop; background = pause with `midiPorts []`), manifest
  `uses-feature android.software.midi required=false`.
- Tests: 137 unit, 59 device on the API 37 emulator incl. `MidiBridgePageTest` (a TestServer page with a
  fake source: ports then messages, nothing after midiStop or a new load, no bridge for another origin,
  no "midi" without a source). One full run had 2 certificate tests time out right after the emulator
  booted; they passed on reruns (waits raised to 20 s). Lint clean. 0.4.0 (versionCode 4) built and
  signed. Tablet check with the user pending (OPEN_QUESTIONS); 0.3.0 (HTTPS) check also still pending.
- Tablet check of part A with the user (Android 17, SMC-PAD by USB-C, server at 10.1.1.77 with HTTPS,
  debug build over wireless adb): every message arrived twice — the SMC-PAD mirrors ports 0 and 1. The
  user chose to drop cross-port copies: `MidiDuplicateFilter` (+9 tests, +1 session test). Then: each
  message once; name "SINCO" stable across replug; no Activity restart; no USB permission; stop,
  background and "Change server" close the ports. Knobs send absolute 0–127. Also verified: wss works
  with the accepted self-signed certificate (0.3.0). Gates on the tablet: 147 unit + 59 device tests,
  lint clean; 0.4.0 rebuilt and signed.

## 2026-12-22 — MIDI controllers, part B (0.5.0)
- Feature `"midiBluetooth"`: list/add/forget → `midiBluetooth`. Shared: `BluetoothMidi`,
  `BluetoothMidiMemory`, `BluetoothMidiReconnector` (+21 tests incl. bridge messages). Android:
  `AndroidBluetoothMidi` (CompanionDeviceManager picker, `openBluetoothDevice`, reconnect, state
  receiver, disassociate), `BluetoothMidiStore`, `AndroidMidiSource` hand-over of app-opened BLE devices,
  `MidiBridge` handling, console launchers (permission, enable, picker), manifest.
- On the tablet (Android 17) driving the bridge from the debug page: the SMC-PAD was picked in Android's
  dialog and read over BLE as "SMC-PAD" (no copies); reconnect after controller off/on, Bluetooth off/on
  and app restart; forget removes everything. Fixed on the way: repeated identical `midiBluetooth` on
  Bluetooth state changes; the BLUETOOTH permission making Bluetooth a required feature; a page test that
  read the page too early under load. Gates on the tablet: 168 unit + 62 device tests, lint clean;
  0.5.0 (versionCode 5) built and signed.
- Handoff prompt for the server repo written: docs/server-handoff/bluetooth-card.md (Bluetooth card + doubled USB messages).

## 2026-12-22 — MIDI behind other apps (0.6.0)
- User's need: Mixing Station in front (audio) while the SMC-PAD drives the lights; also screen off.
  Plan agreed: foreground service only while reading, Stop button, Stop tells the page (contract change
  allowed: `midiStopped`; handoff docs/server-handoff/midi-background.md).
- Shared: `MidiKeepAlive`, `MidiBackgroundRules` (+6 tests), `AppBridge.features(midiBackground)` and
  `midiStopped` (+1 test). Android: `MidiKeepAliveService` + `AndroidMidiKeepAlive` (notification with
  Stop, wake/Wi-Fi locks only while hidden), `MidiBridge` (`onBackground`/`onForeground`/
  `stopRequestedByUser`), console wiring (notification permission, renderer priority), manifest
  permissions and service, strings en/pt-BR, notification icon. Page tests: reading goes on behind
  another app with the keep-alive; pauses without it; Stop → `midiPorts []` then `midiStopped`, nothing
  after.
- Docs: BRIEF §6, DECISIONS, OPEN_QUESTIONS (tablet check, Samsung battery, Play Console foreground
  service declaration), RELEASE, privacy policy and listing (background paragraph). 0.6.0 (versionCode 6)
  built and signed; 175 unit tests, lint clean.
- First device run on the tablet: the tablet went to sleep mid-run (lock screen), so every test after
  that failed with "No compose hierarchies". Rerun unlocked: 65/65 device tests pass on the tablet;
  debug build installed. Real check by the user on the tablet (Mixing Station in front, screen off,
  Stop): worked well. Committed (c3e66b9). The user uploaded 0.6.0 (foreground service declaration,
  privacy policy republished). Next: the server handoffs (bluetooth-card.md, midi-background.md).
