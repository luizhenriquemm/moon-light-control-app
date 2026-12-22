# Decisions

Append-only: date — decision (rationale). Superseded decisions stay, with a later entry saying so.

- 2026-11-16 — Separate repository from the MoonLightControl server.
- 2026-11-16 — **Option 1: native shell around a WebView** that loads the web UI from the server itself
  (same origin), instead of bundling the UI (would hit the server's cross-site protection and version
  skew) or rewriting it natively (every feature twice). New server features appear with no app change.
- 2026-11-16 — **Host registry** in the app: several saved servers (name, address, port, HTTPS), one
  default that can open automatically — the server's IP changes between venues.
- 2026-11-16 — Self-signed HTTPS handled by trust on first use (pinned SHA-256 per host), never by
  accepting every certificate.
- 2026-11-16 — Fully offline: no analytics, no remote config, nothing fetched from the internet.
- 2026-11-16 — **App ↔ web UI bridge, protocol 1** (BRIEF §6): JSON string messages over
  `addWebMessageListener` ("MoonLightApp", current host origin only). First use: an explicit logout in the
  app returns to the host list (browser: login screen, unchanged); "Change server" leaves while keeping the
  login. Expired/ended logins still show the web login screen. Auto-open never right after leaving a host.
- 2026-11-16 — Server side of the bridge implemented (server repo, `web/src/lib/appBridge.ts`); app-only
  options appear only for features listed in the app's `hello`; receivers accept any `v` ≥ 1.
- 2026-11-16 — Launcher name: **MoonLightControl**.
- 2026-11-16 — Distribution: sideloaded APK first, **Google Play** once v1 is finished (so: release signing,
  Play policies, Data safety form and a privacy policy are part of the release milestone).
- 2026-11-16 — Form factors: tablets **and phones** (layouts must work in portrait too; tablet landscape
  stays the primary target). **iOS is a future target**; Android first (the only device the user has).
- 2026-11-16 — Discovery (BRIEF §7) is **in v1**, before the first release.
- 2026-11-16 — Start behavior (replaces "default host + auto-open"): on a cold start, if the **last used
  host** answers `GET /api/v1/health`, the app opens it directly; otherwise it shows the host list. No
  auto-resume when the user's last action on that host was an explicit logout or "Change server".
  The per-host `isDefault` flag is dropped; a setting can turn auto-resume off.
- 2026-11-16 — Minimum Android version: **8.0 (API 26)**.
- 2026-11-16 — **Stack: option A** — Kotlin; a **Kotlin Multiplatform shared module** for platform-free
  logic (host model, validation, URL building, discovery scan, bridge protocol, health client) so a
  future iOS app reuses it; Android UI in Compose (portable to Compose Multiplatform later); WebView
  glue stays per platform. Rejected: plain Android only (iOS would rewrite everything), Flutter/React
  Native (WebView TLS pinning, bridge and downloads would depend on third-party plugins).
- 2026-11-16 — Icon: a white crescent moon on a black background (two colors only).
- 2026-11-17 — Project layout: Gradle modules `:shared` (Kotlin Multiplatform, Android target only
  for now; tests in `commonTest`, run by `./gradlew test` through an alias of `testAndroidHostTest`)
  and `:androidApp` (Compose + WebView). Package/applicationId `io.github.luizhenriquemm.moonlightcontrol`.
  Toolchain: AGP 9.5.1, Kotlin 2.4.21, Gradle 9.9.1 (wrapper, checksum pinned), Compose BOM 2026.09.00.
- 2026-11-17 — **targetSdk 37 + `ACCESS_LOCAL_NETWORK`**: Android 17 blocks all LAN traffic (WebView
  included) for apps targeting 37 unless the user grants this runtime permission ("Nearby devices").
  The app requests it before opening a server and explains how to enable it if denied. On Android < 17
  nothing is asked. (Source: developer.android.com/privacy-and-security/local-network-permission.)
- 2026-11-17 — Android UI strings stay in `res/values*/strings.xml` (Jetpack Compose in `:androidApp`);
  if screens move to Compose Multiplatform for iOS, strings move with them then.
- 2026-11-17 — Addresses typed by the user are canonicalized like a browser would (lower-case host,
  compressed IPv6, default port 8080 even with an explicit scheme, path dropped, default ports omitted
  from the origin) so the stored origin matches the WebView's for the app bridge.
- 2026-11-17 — The console survives a WebView renderer crash (`onRenderProcessGone` → fresh WebView
  reloading the server) instead of crashing the app mid-show.
- 2026-11-17 — **Recent servers on the start screen** (user request): up to 5, most recent first, one
  per address (scheme + host + port), added/moved to the top only when the console's main frame
  finished loading without error; each can be removed. One tap opens it. Stored with DataStore as a
  versioned JSON file (`recent_servers.json`, unknown fields ignored, invalid entries skipped, corrupted
  file → empty list). First step of milestone 2; named hosts / editing / auto-resume still to come.
- 2026-11-17 — **"Keep me logged in" needs no change on either side**: the server's `mlc_login` cookie
  is already persistent (Max-Age 30 days, renewed while used) and the WebView keeps it across app
  restarts (`CookieManager.flush()` in `onPause`; checked in the tablet's cookie store). Tapping a
  recent server therefore logs in automatically. No checkbox added; the server repo was not changed.
- 2026-11-17 — `connectedAndroidTest` leaves the app installed
  (`android.injected.androidTest.leaveApksInstalledAfterRun`): uninstalling wiped the real tablet's
  login and recent servers.
- 2026-11-17 — Display name (launcher, start screen, system dialogs): **"Moon Light Control"**, with
  spaces (supersedes "MoonLightControl" of 2026-11-16 for the app label only; the product, package id,
  user-agent token `MoonLightControlAndroid` and docs keep the one-word name).
- 2026-11-17 — **Discovery ("Find servers") moved forward from milestone 4** (user request): a button
  on the start screen scans the device's IPv4 subnet(s) on every Wi-Fi/Ethernet network (all of them,
  not only the default one), limited to the device's own /24, port 8080, `GET /api/v1/health`, 64 in
  parallel, connect timeout 700 ms / read 1.5 s, body capped at 4 KB, through the network it belongs to
  (`Network.openConnection`). A host counts as a MoonLightControl server only if the body has the exact
  health shape (status "ok", version, commit, uptimeSeconds). Results appear as they answer, show the
  server version and open with one tap; they are kept in memory only (the recent list is the
  persistent one). Android 17: the scan asks for `ACCESS_LOCAL_NETWORK` first, like opening a server.
  No server change.
- 2026-11-17 — **Package / applicationId `br.com.moonaudio.moonlightcontrol`** (supersedes
  `io.github.luizhenriquemm.moonlightcontrol`; Kotlin packages and the shared namespace follow). The
  user owns moonaudio.com.br; changed before any release because it is permanent on Google Play.
- 2026-11-17 — **Publisher: the user as an individual** (Moon Audio has no CNPJ yet). Consequences for
  the release milestone: Google Play personal account → closed test with ≥ 12 testers opted in for
  14 consecutive days before production; Android developer verification (enforced in Brazil since
  2026-09-30) as an individual, which also covers APKs distributed outside Play (or "limited
  distribution" to ≤ 20 devices without verification). The domain hosts the privacy policy and the
  product page; it is not required for an individual account (organizations must verify a website).
- 2026-11-17 — **Milestone 3 (console polish)**, as built:
  - Full screen always while the console is shown (system bars hidden, transient on swipe; restored on
    the start screen); only the display cutout is padded, so a swipe never resizes the page mid-show.
  - Screen kept on always while the console is shown (`View.keepScreenOn` on the WebView).
  - No app settings screen yet (keep-awake/full screen are not optional); orientation not locked:
    Android 16+ ignores locks on large screens for apps targeting new SDKs, and the UI works rotated.
  - Native error view for main-frame failures (network error, HTTP error status, refused
    certificate): address + reason, "Try again" and "Change server".
  - Show export: the WebView's download → system "save as" (SAF `CreateDocument`) with the name from
    `Content-Disposition` (`filename*` UTF-8 first), fetched by the app with the page's cookie and
    user agent (pinned TLS for self-signed HTTPS). Not `DownloadManager` (it cannot use the pin).
  - Show import: `onShowFileChooser` → SAF `OpenDocument("*/*")`; the callback is always answered.
  - Self-signed HTTPS, trust on first use: only the chosen server's exact origin can be trusted; the
    dialog shows the SHA-256 fingerprint; a different certificate later gets a red "certificate
    changed" warning where Cancel is the prominent button. Accepted fingerprints persist per origin
    (`trusted_certificates.json`). Note: Chromium itself remembers an accepted certificate per host
    for the rest of the process.
  - App bridge protocol 1 via `WebViewCompat.addWebMessageListener` for the server's exact origin,
    main frame only: `ready` → `hello` (features logout, switchHost); `logout` → flush cookies + start
    screen; `switchHost` → start screen. Verified against the real server (the web UI's "Change
    server" link appears and works).
- 2026-11-17 — Release build: R8 + resource shrinking; signed with the user's **upload key** (Play App
  Signing holds the app signing key), created by `tools/create-upload-key.ps1` into
  `%USERPROFILE%\.android-signing\` (never in the repo; password only in that properties file).
  Debug builds get `applicationIdSuffix ".debug"` and the label "Moon Light Control (debug)", so
  development and tests never touch the installed real app.
- 2026-11-17 — "About" dialog (info button on the start screen): version, GPL notice, source link,
  "© 2026 Moon Audio". Store graphics generated from the launcher crescent (`tools/store_graphics.py`).
- 2026-11-17 — Contact e-mail for the store and privacy policy: contato@moonaudio.com.br. App
  repository made public by the user (GPL source link in About). Google's reviewers get an
  explanation only ("App access" text in docs/store/listing.md), no demo server.
- 2026-11-17 — The server repository stays private; the reviewers' "App access" text only covers the app's own screens and names contato@moonaudio.com.br.
- 2026-11-25 — **Default server port 23232** (follows the server repo's change of the same day; was
  8080): `DEFAULT_SERVER_PORT` is used for typed addresses without a port and by "Find servers" (which
  now scans only 23232). Servers still on 8080 are reached by typing `:8080`; recent entries saved with
  8080 keep it (shown as `host:8080`, removable). Release 0.2.0 (versionCode 2). Store texts and the
  privacy policy (re-dated 2026-11-25) mention 23232 — the published page must be updated.
- 2026-12-22 — **HTTPS by default on the server (builds from 2026-12-21)**: the app adapts (0.3.0):
  - One way to learn how a server answers (`ServerProbe`, shared): plain HTTP health, redirects not
    followed; valid body = http server; a redirect to https on the same host and port, or a 400 (older
    server with HTTPS on) = ask the same host and port over https; anything else = no server. A silent
    host is asked once; a redirect to another host or port is never followed.
  - The https health request accepts any certificate (it runs before the user accepted one); that TLS
    is private to the probe (`HealthClient`): one connection, no cookie, health URL only. The WebView
    and downloads stay pinned.
  - "Find servers" lists https servers as https. Typed addresses: a scheme is respected (`http://`
    still moves to https if the server redirects); without one the server is asked, and HTTPS is assumed
    when nothing answers. Saved http servers are checked when opened and replaced in place by their
    https address (no duplicate). The app never moves a server from https to http by itself.
  - Console safety net: an http page redirected to https on the same host and port switches the console
    to the https origin instead of showing a certificate error.
  - `ServerAddress.label`: https is the normal case → `10.1.1.20`; http is spelled out → `http://10.1.1.20`.
  - First-use certificate dialog is calm ("this is normal", compare with `tls status`, "Trust and
    connect" prominent); the "unknown certificate for this address" warning stays loud (Cancel prominent).
  - Accepted certificates: a set of up to 5 per origin (most recent first); a new one gets the loud
    warning and is added, not replacing. `trusted_certificates.json` version 1 (one per origin) is read
    as sets of one and written back as version 2. Downloads trust exactly the certificate the console's
    page is using now (and only if it is in the set).
  - Users notice, once per server that moves to https: the certificate dialog, a new login, and the web
    UI's display preferences back to defaults (theme, language, faders per page) — cookie and
    localStorage are per origin, and http and https are different origins.
- 2026-12-22 — **MIDI controllers, part A (0.4.0)**, bridge feature `"midi"` (contract by the user,
  server side already implemented; BRIEF §6). The app only transports: `android.media.midi` →
  `midiPorts`/`midi` to the page. Shared, platform-free: `MidiFramer` (one per output port: running
  status, split/joined messages, real-time bytes anywhere, sysex and system common skipped; only
  0x80–0x9F/0xB0–0xCF kept), `MidiPortNames`, `MidiSession` (start/stop/pause/resume behind a
  `MidiSource` interface), `MidiOutbox` (ordered queue; merges only consecutive values of the same knob).
  Android: `AndroidMidiSource` (MidiManager; byte-stream transport API on 33+; virtual devices
  excluded; all output ports opened), `MidiBridge` (per WebView; posts on the main thread with the
  current page's reply proxy). Background = pause (page gets `midiPorts []`), foreground = resume.
  Device names and properties are logged (tag `AndroidMidiSource`) to check what the tablet reports.
- 2026-12-22 — **MIDI: copies across a controller's ports are dropped** (user's choice among three
  options, after the tablet showed every SMC-PAD message twice): `MidiDuplicateFilter` per controller —
  a message identical to one from another output port of the same controller less than 50 ms earlier,
  not yet matched by a copy from this port, is dropped. Same-port repeats are never dropped. Android
  delivers a controller's ports one at a time (a lock per opened device) so the filter needs no
  threads of its own. Rejected: locking onto the first port that speaks (would lose controllers that
  split pads and knobs across ports), reading port 0 only.
- 2026-12-22 — MIDI part A checked on the real tablet (Galaxy Tab S10 FE, Android 17) with the user
  and the SMC-PAD by USB-C: name "SINCO" (PRODUCT; NAME is "Jieli Technology SINCO", no connection
  number), 3 output ports (0 and 1 mirrored, 2 silent), one line "Este aparelho"; no USB permission
  dialog; plugging/unplugging does not restart the Activity (current configChanges suffice) and keeps
  the name and mapping; stop, background (ports [] then the list again) and "Change server" close the
  ports. Pads: notes 21–34, channel 1, velocity-sensitive, note off = 0x80 with velocity 64. Knobs:
  control changes (31, 32, 36 seen) with **absolute** values 0–127, one step per click. Up to ~300
  messages/s reached the page (before the copy filter).
- 2026-12-22 — **MIDI controllers, part B (0.5.0)**, feature `"midiBluetooth"` (contract by the user;
  BRIEF §6). Finding: CompanionDeviceManager with a BLE filter on the MIDI service UUID — works on the
  tablet (Android 17), so no own scan and no location permission. `BLUETOOTH_CONNECT` asked on the first
  "add" only; `BLUETOOTH`/`BLUETOOTH_ADMIN` up to API 30; `uses-feature` bluetooth, bluetooth_le,
  companion_device_setup all `required="false"` (the BLUETOOTH permission alone would make Bluetooth
  required on Play). Shared: `BluetoothMidi` interface, `BluetoothMidiMemory` (≤ 16, unique names,
  stored in `bluetooth_midi.json`), `BluetoothMidiReconnector` (5 s retry, 20 s attempt timeout, stop
  cancels everything, late answers closed). Android: `AndroidBluetoothMidi` (`openBluetoothDevice`; the
  opened device is handed to `AndroidMidiSource`, which never reports/opens it again from the device
  callback and turns its removal into a "dropped"), Bluetooth on/off by broadcast, forget →
  `disassociate`. `midiBluetooth` is sent only when the status changed (Android reports one on/off
  several times); explicit requests are always answered. Background closes Bluetooth connections too.
- 2026-12-22 — Part B checked on the tablet with the user (the server card does not exist yet: the
  messages were sent from the debug page): picker shows the SMC-PAD, name "SMC-PAD" (one output port
  over BLE, no copies), pads/knobs as over USB, controller off/on and app restart reconnect within ~5 s,
  Bluetooth off → `state:"off"`, on → reconnect; USB plugged while BLE connected → two ports ("SMC-PAD",
  "SINCO"); forget → closed, gone, association removed, no reconnect.
- 2026-12-22 — **MIDI behind other apps (0.6.0)**, feature `"midiBackground"` (user's request: Mixing
  Station in front for audio while the SMC-PAD drives the lights; also with the screen off). The user
  chose: the keep-alive runs **only while the page reads** (`midiStart` … `midiStop`, i.e. "use this
  device's controllers" on), with a **Stop** button in its notification; Stop tells the page (contract
  change allowed by the user: new app → web message `midiStopped` with `reason:"user"`, sent after
  `midiPorts []`; server handoff in docs/server-handoff/midi-background.md). Android: foreground service
  `MidiKeepAliveService`, type `connectedDevice` (prerequisite met by `CHANGE_NETWORK_STATE`), channel
  of LOW importance, id 23232; `POST_NOTIFICATIONS` asked once (refused = the service still runs, the
  notification is only hidden); while the app is not visible a partial wake lock (12 h timeout) and Wi-Fi
  locks (low latency on 29+ plus high perf; Android honors low latency only with the screen on, high perf
  stops having an effect on recent versions, so Wi-Fi power save may add latency with the screen off —
  to measure on the tablet) — released as soon as the app is visible again. The
  WebView's renderer keeps `RENDERER_PRIORITY_IMPORTANT` when hidden (not waived). Shared:
  `MidiKeepAlive` interface, `MidiBackgroundRules` (when to start/stop, what background means). If Android
  refuses the service (e.g. background start restrictions), the 0.5.0 behavior applies (pause,
  `midiPorts []`). Rejected: always-on service (user wanted it only while reading), a native MIDI → server
  path bypassing the page (would duplicate the server's mapping logic).
