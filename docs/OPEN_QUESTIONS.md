# Open questions

When answered, record the answer in DECISIONS.md and remove it from here.

## Pending
- MIDI part A: checked on the tablet 2026-12-22 (DECISIONS). Still to confirm by the user: the UI stays
  fluid while a knob turns fast; logging out stops the reading (same code path as "Change server",
  which was checked).
- For the server repo (not this one): the server reads every output port of a controller plugged into
  it, like the app. The SMC-PAD mirrors its output on two USB ports, so the server probably gets every
  message twice too; the app drops such copies (`MidiDuplicateFilter`, 50 ms) — the server may need
  the same.
- For the server repo: the "Bluetooth on this device" card and the doubled SMC-PAD messages — handoff
  prompt ready in docs/server-handoff/bluetooth-card.md (the user pastes it in the server session).
- MIDI part B: checked on the tablet from the debug page (DECISIONS 2026-12-22). To redo with the
  server's "Bluetooth on this device" card when it exists (steps 7–12 of the user's list), and with the
  Raspberry Pi paired to the SMC-PAD at the same time (only one of them gets it: the other keeps
  retrying quietly, `connected:false`).
- With USB and Bluetooth both connected, the SMC-PAD shows as two ports and each pad probably arrives
  twice (once per transport). The user said not to merge names; decide whether the server should warn.
- MIDI behind other apps (0.6.0): checked on the real tablet by the user (2026-12-22: "worked well").
  Still to watch in real use (long shows): Chromium throttling the hidden page's timers (the web
  UI's WebSocket reconnect), Samsung battery optimization (if reading stops after a while: Settings →
  Battery → Background usage limits → "Never sleeping apps", or "Unrestricted" for the app).
- For the server repo: turn "use this device's controllers" off on `midiStopped`, explain the background
  notification on the MIDI screen, keep MIDI and the WebSocket working with the page hidden — handoff
  prompt in docs/server-handoff/midi-background.md.
- Play Console for 0.6.0: declare the foreground service type "connected device" (App content →
  Foreground service permissions: what it does, why the user notices it, and a short video of the
  notification while another app is in front); republish the privacy policy (background/notification
  paragraph). Data safety unchanged.
- Store/policy for 0.5.0: republish the privacy policy (MIDI and Bluetooth paragraphs added); Data
  safety stays "no data collected" (controller names/addresses and MIDI messages go only to the user's
  own server); Android's "Nearby devices" permission text is the system's and cannot be changed.
- With the user, on the real tablet and an upgraded server (HTTPS by default, 0.3.0): "Find servers"
  finds it as https; accept the certificate (compare with `sudo moonlightcontrol tls status`); log in;
  the status dot stays green (WebSocket over wss with the accepted self-signed certificate:
  **verified** 2026-12-22, debug build against 10.1.1.77); export a show over https; close and reopen
  without being asked again; an old recent entry `http://…` moves to https in place.
- Manual checks still to do on the real tablet with the real server: log in → Settings → Account →
  Log out (back to the start screen); export a show (save dialog, accented name); import a show
  (creates data on the server — the user's call); faders with several fingers.
- Does the user want an option to **not** stay logged in (e.g. a shared tablet)? Logins persist
  30 days today. App-only option: forget a server's cookie when leaving it; a "remember me" checkbox
  on the web login would need the server repo.
- Milestone 2 scope after the recent-servers list: are names / editing / auto-resume of the last
  server still wanted, or is the recent list enough?
- To verify in milestone 3: on large screens (tablets), recent Android versions ignore an app's
  orientation lock for apps targeting new SDKs — "landscape by default" may not be enforceable; the
  native screens must work in portrait anyway. Check on the real tablet.
- Android 17: the console works on the real tablet (Android 17, 2026-12-22); "Find servers" with
  `ACCESS_LOCAL_NETWORK` still to try there. iOS will need the "Local Network" prompt
  (`NSLocalNetworkUsageDescription`).
- Phones: on a lighting Wi-Fi without internet while mobile data is on, Android may route the WebView's
  traffic through mobile data (default network). Discovery already binds to the Wi-Fi network; the
  console may need `bindProcessToNetwork`. Check on a phone.
- Discovery only finds servers on the default port (23232) in the device's /24. For the server repo (not this one):
  an mDNS/DNS-SD advertisement and/or a product field in `/api/v1/health` (e.g.
  `"product":"moonlightcontrol"`) would make discovery simpler and unambiguous.
- Release (see docs/RELEASE.md): 12 testers for 14 days (privacy policy live at
  https://www.moonaudio.com.br/moonlightcontrol/privacidade.html; screenshots done).
- If Moon Audio gets a CNPJ later: an organization account (D-U-N-S + website verified in Search
  Console) skips the 12-tester rule; the package id already fits.
