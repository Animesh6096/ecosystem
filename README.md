# Ecosystem

Android ↔ Mac continuity. `mac/` = SwiftUI menu bar app (server). `android/` = Kotlin + Compose app (client).

## Build

```sh
mac/build.sh                     # → mac/build/Ecosystem.app
cd android && JAVA_HOME=/opt/homebrew/opt/openjdk@21 gradle assembleDebug
adb install -r android/build/outputs/apk/debug/Ecosystem-debug.apk
```

Interop test (Kotlin client vs running Mac app): launch `Ecosystem.app/Contents/MacOS/Eco --pair`, then
`ECO_PAIR=<printed uri> ECO_PORT=<port from lsof> gradle testDebugUnitTest`.

## Protocol v1

- Discovery: Mac advertises Bonjour `_eco._tcp` named after the Mac. Phone resolves it via NSD.
- Pairing: Mac QR = `eco://pair?n=<mac name>&k=<mac P-256 public key>&t=<16-byte one-time token>` (base64url).
- Frames: 4-byte big-endian length + payload.
- Handshake: client then server send plaintext JSON hello `{name, pk, e[, pair]}` (static + ephemeral P-256 SPKI keys).
  `ikm = ECDH(e,e) ‖ ECDH(client e, mac static) ‖ ECDH(client static, mac e) [‖ token]`,
  `salt = SHA-256(clientHello ‖ serverHello)`, keys = HKDF-SHA256 with info `c2s` / `s2c`.
- After that every frame is AES-256-GCM (nonce = 4 zero bytes + 8-byte counter per direction) over JSON `{t: ...}`.
  The first encrypted message from each side proves key possession; Mac only trusts the phone key stored at pairing.
- Messages:
  - `info {name}` — first message each way.
  - `hb {bat, chg, sig}` — phone every 20 s with battery/charging/signal; Mac replies `hb {bat, chg, free, total}` (Mac battery, free/total disk GB). Mac's `info` also carries `os`.
  - `lock` (phone → Mac) — sleeps the display.
  - `ping` (phone → Mac), `ring` / `stopring` (Mac → phone, alarm until stopped, app opened or 30 s), `ringend` (phone → Mac).
  - `clipimg {data}` — clipboard image (PNG), both ways.
  - `capture {mode: photo|scan}` (Mac → phone) — opens camera / document scanner; result returns as `file {…, clip: true}` and lands on the Mac clipboard.
  - `mute {pkg}` (Mac → phone) — adds an app to the phone's "Notifications on Mac" off-list.
  - `clip {text}` — both ways. Mac sends on every copy (skips `org.nspasteboard.ConcealedType`); phone sends on tap/share.
  - `notif {key, app, title, text, reply}`, `unnotif {key}` (phone → Mac), `reply {key, text}` (Mac → phone).
  - `file {name, off, last, data[, auto]}` — 1 MB base64 chunks; saved to Downloads on either side. `auto` (phone photo sync) → Mac `~/Pictures/Ecosystem`; screenshots also go on the Mac clipboard.
  - `call {name}`, `callend` (phone → Mac, from the dialer's call notification), `call {act: answer|decline|silence}` (Mac → phone).
  - `media {title, artist, playing}` (phone → Mac), `media {cmd: play|pause|next|prev}` (Mac → phone).
  - `open {url}` — phone → Mac opens in browser; Mac → phone posts a tap-to-open notification.
