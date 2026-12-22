The Android app now supports Bluetooth LE MIDI controllers (app 0.5.0, bridge feature "midiBluetooth").
The app side is finished and was checked on the tablet; the web UI still has no way to drive it. Build the
web UI's "Bluetooth on this device" card. Read CLAUDE.md, docs/API.md ("Android app bridge"),
web/src/lib/appBridge.ts and the MIDI screen's code first. Then tell me your plan in a few lines before
writing code.

## What the app does (already implemented, do not change it)
Android offers a BLE MIDI controller to apps only after an app opens it; it cannot be paired from Android's
Bluetooth settings. The app finds a controller once with Android's own picker, remembers it (Bluetooth
address and name, at most 16) and, while the page reads MIDI (between midiStart and midiStop), connects it
and reconnects it every 5 seconds after a failure or a drop. A connected Bluetooth controller is an
ordinary port in midiPorts and plays through "midi" messages exactly like one on USB-C. The app has no MIDI
screen of its own: the user starts everything from the web UI.

## The contract (bridge protocol 1, feature "midiBluetooth")
hello lists "midiBluetooth" (together with "midi") only when the device can do it. Show the card only then.

| Direction | Message | Meaning |
|---|---|---|
| web → app | {"v":1,"type":"midiBluetoothList"} | the app answers midiBluetooth at once |
| app → web | {"v":1,"type":"midiBluetooth","state":"on","devices":[{"id":"FE:9B:A7:A0:1A:8D","name":"SMC-PAD","connected":true}]} | the controllers the app remembers; sent after midiStart, after midiBluetoothList, after midiBluetoothAdd and midiBluetoothForget, and on every change (connected / disconnected, Bluetooth turned on or off) |
| web → app | {"v":1,"type":"midiBluetoothAdd"} | find a new controller: the app asks Android's "Nearby devices" permission the first time, asks to turn Bluetooth on if it is off, then shows Android's list of BLE MIDI controllers. Picked → remembered and, while reading, connected. Cancelled, refused or already 16 → midiBluetooth again, unchanged |
| web → app | {"v":1,"type":"midiBluetoothForget","id":"FE:9B:A7:A0:1A:8D"} | close it and forget it; an invalid address is ignored (no answer) |

- "state": "on"; "off" (Bluetooth is off in Android); "denied" (the user refused the permission); "unsupported".
  With anything but "on", devices are still listed, none connected.
- "id" is the Bluetooth address (upper case). "name" is exactly the port name that appears in midiPorts
  while the controller is connected, so mappings work by name as for USB controllers.
- List, Add and Forget work without midiStart, but the app connects only while reading (between midiStart
  and midiStop, and not while the app is in the background).
- Unknown fields must be ignored; accept any v ≥ 1, as for the rest of the bridge.

## The card ("Bluetooth neste aparelho" / "Bluetooth on this device"), on the MIDI screen's controllers tab
- Next to "Controladores neste aparelho" and apart from "Bluetooth no servidor" (that one is the Raspberry
  Pi's own Bluetooth; this one is the tablet's).
- When it appears: send midiBluetoothList; render every midiBluetooth that arrives (the latest wins).
- List: each remembered controller with its name, a green dot when connected, and a "Forget" button
  (midiBluetoothForget with its id; ask for confirmation).
- "Add a Bluetooth controller" button → midiBluetoothAdd. Show a waiting state until the next midiBluetooth
  arrives (the app always answers, also on cancel).
- By state: "off" → ask the user to turn Bluetooth on in Android (the app will also offer it on Add);
  "denied" → explain that "Nearby devices" must be allowed in the app's Android settings; "unsupported"
  → hide the card.
- When reading is off ("Use this device's controllers" not on), say that Bluetooth controllers connect only
  while it is on.
- A Bluetooth controller in midiPorts is just a controller: same "known controllers" list, same mapping,
  same name rules as one on USB-C. Over Bluetooth the M-VAVE SMC-PAD is "SMC-PAD"; over USB it is "SINCO".
  With the cable plugged in and Bluetooth connected the tablet shows both ports and each pad probably
  arrives twice (once per transport). Don't merge them; decide with me whether the UI should warn when two
  connected controllers look like the same one.
- All strings through t(), en and pt-BR. Tests (Vitest) for: rendering each state, Add/Forget sending the
  right messages, the waiting state ending on the next midiBluetooth, the card hidden without
  "midiBluetooth" in hello. Update docs/API.md ("Android app bridge") with the four messages above.

## A related bug to check on the server
The app reads every output port of a controller and found that the SMC-PAD over USB plays everything on
output ports 0 AND 1 (port 2 stays silent): without care every pad arrives twice (a scene toggled on and
off by one press). The app now drops copies: a message identical to one from another output port of the
same controller within 50 ms is dropped; repeats on the same port are never dropped. The server also reads
every output port of controllers plugged into the Raspberry Pi, so it very likely has the same problem
with the SMC-PAD: check it and fix it the same way.

## Check with me on the real tablet (app 0.5.0 or the debug build)
1. Forget the SMC-PAD on the Raspberry Pi first, or turn the Pi's Bluetooth off: a BLE controller accepts
   one connection at a time.
2. Unplug the USB cable. "Add a Bluetooth controller" → Android's dialog lists the SMC-PAD → pick it → it
   appears connected in the card and in the controller list as "SMC-PAD".
3. Pads work as over USB-C (mapping, learn, other screens).
4. Turn the controller off and on: it comes back within a few seconds. Restart the app: same.
5. Bluetooth off in Android: the card says so; on: it reconnects.
6. Forget it: it disappears and does not come back.
Don't move any light without asking me.
