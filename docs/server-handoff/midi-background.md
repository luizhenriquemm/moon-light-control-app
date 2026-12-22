The Android app (0.6.0, bridge feature "midiBackground") now keeps reading this device's MIDI controllers
while another app is in front (the user runs Mixing Station for audio and plays lights from the SMC-PAD at
the same time) and with the screen off. This adds one message to the bridge contract (agreed with me,
2026-12-22). Read CLAUDE.md, docs/API.md ("Android app bridge"), web/src/lib/appBridge.ts and the MIDI
screen's code first. Then tell me your plan in a few lines before writing code.

## What the app does (already implemented, do not change it)
Between midiStart and midiStop the app runs an Android foreground service with a permanent notification:
"Controllers in use: SMC-PAD" (or "Waiting for MIDI controllers") and a **Stop** button. While it runs, going
to the background no longer pauses reading: the page keeps receiving midiPorts and midi exactly as in the
foreground, and the app keeps the CPU and Wi-Fi awake while it is not visible. If Android refuses the
service, the app falls back to the 0.5.0 behavior (midiPorts [] in the background, the real list on return).
midiStop, a reload, leaving the console and a dead renderer stop the service as before.

Important for the web UI: the page itself keeps running in the background (the WebView is not paused),
but Chromium may throttle its timers. The WebSocket and the MIDI → server path must keep working with the
tab hidden (document.visibilityState === "hidden"): don't stop or delay MIDI handling, reconnects or the
WebSocket because the page is hidden.

## The contract (bridge protocol 1, feature "midiBackground")
hello lists "midiBackground" (only together with "midi") when the app can keep reading in the background.

| Direction | Message | Meaning |
|---|---|---|
| app → web | {"v":1,"type":"midiStopped","reason":"user"} | the user pressed Stop in the app's notification. The app already closed everything and sent midiPorts [] right before; it reads nothing more until the next midiStart. |

- On midiStopped: turn "Use this device's controllers" off and remember it, exactly as if the user had
  turned it off on the MIDI screen (so the next page load does not send midiStart again). Don't send
  midiStop in reply (harmless, but not needed).
- reason is "user" for now; treat any other value the same way. Unknown fields ignored, any v ≥ 1, as for
  the rest of the bridge.
- An older app never sends it; an app without "midiBackground" behaves as 0.5.0.

## On the MIDI screen ("Controladores neste aparelho" card)
- When hello has "midiBackground", add a short line under the switch: "Os controladores continuam
  funcionando com outro app na frente e com a tela apagada. Uma notificação fica visível enquanto isso; o
  botão Parar dela desliga esta opção." / "Controllers keep working with another app in front and with the
  screen off. A notification stays visible meanwhile; its Stop button turns this option off."
- Without "midiBackground": "Os controladores param quando o app sai da tela." / "Controllers stop when
  the app leaves the screen."
- All strings through t(), en and pt-BR. Tests (Vitest) for: midiStopped turns the option off and persists
  it; no midiStart on the next load afterwards; the line shown only with "midiBackground". Update
  docs/API.md ("Android app bridge") with the feature and the message.

## Check with me on the real tablet (debug build or 0.6.0)
1. Turn "Use this device's controllers" on: the notification appears with the controller's name.
2. Open Mixing Station (or any app) in front for a while: the pads still change the lights (I'll choose
   what to trigger). Same with the screen off.
3. Back to Moon Light Control: nothing was lost, the option is still on.
4. Stop in the notification: the notification goes away, the option turns off on the MIDI screen and stays
   off after a reload.
Don't move any light without asking me.
