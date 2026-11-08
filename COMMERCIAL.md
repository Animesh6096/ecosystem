# Commercial readiness plan

What breaks or needs work before Ecosystem could be sold to other people. Written 2026-11-09 against the current build
(tested on a Motorola Edge 60 Pro, Android 17, and macOS 27). Items marked *unverified* have not been tested on the
devices in question.

## Plan (in order of payoff)

1. **Developer ID + notarization** for the Mac app ($99/yr Apple Developer Program). Today it is ad-hoc signed, so
   Gatekeeper blocks it on any other Mac.
2. **Answer calls with `ANSWER_PHONE_CALLS`** (`TelecomManager.acceptRingingCall` / `endCall`) instead of the dialer
   notification's answer/decline intents, which only some dialers provide.
3. **Per-OEM battery onboarding**: guided screens for Xiaomi/HyperOS, Samsung, Oppo, Vivo, Realme autostart and
   "no restrictions" settings, so the background connection survives.
4. **Wireless-debugging pairing in the Mac app** (Android 11+ pairing code), plus bundled `scrcpy`, so mirroring needs no
   USB cable and no Homebrew.
5. **Fallback transport** for networks with client isolation (offices, universities, hotels, cafés): Bluetooth LE or a
   cloud relay.
6. **"Advanced" section** for adb-only features, with clear setup instructions; drop their permissions from the Play
   Store build.

## Features that need adb (normal users won't have it)

| Feature | Why | Without adb |
|---|---|---|
| Auto phone→Mac clipboard | `READ_LOGS` is grantable only via adb | Manual: tap tile / share |
| One-time code copying | Android 15+ redacts OTPs unless the `RECEIVE_SENSITIVE_NOTIFICATIONS` app op is allowed (adb only) | Dead on Android 15+; Android 13–14 should work (*unverified*) |
| Phone mirroring, app windows | adb over Wi-Fi needs Developer Options + USB debugging; `adb tcpip` resets on reboot | Plan item 4 removes the cable; Developer Options still required |
| Back/Home/Recents while mirroring | AOSP navbar overlay switch via adb | Likely fails on Samsung (*unverified*); right-click = Back still works |

Fine for normal users: opening a phone notification from the Mac uses "Display over other apps", which users can grant
in Settings.

## OEM differences (built on near-stock Motorola)

- **Background killing** on Xiaomi/HyperOS, Samsung, Oppo, Vivo, Realme drops the connection. Plan item 3.
- **Call Answer/Decline** reads `EXTRA_ANSWER_INTENT` / `EXTRA_DECLINE_INTENT` from the dialer's CallStyle
  notification. Google Phone provides them; Samsung and other dialers may not (*unverified*). Plan item 2.
- **Photo sync** matches `DCIM/Camera` and `Screenshots` paths; some OEMs use other folders.
- **Camera scan** (ML Kit document/code scanner) needs Google Play services: no Huawei or China-ROM phones.

## Impossible on any setup

- **Bluetooth call audio on the Mac**: macOS refuses the Hands-Free (SCO) audio link to third-party apps, both
  directions (tested). Workaround: multipoint earbuds connected to phone and Mac. Only hardware path: an ESP32 acting as a
  Bluetooth headset and exposing USB audio to the Mac.

## Mac side

- **macOS 26+ only**: new Network framework async API and Liquid Glass. Supporting macOS 14–15 means rewriting the
  networking layer.
- **No Mac App Store**: sandboxing blocks running adb/scrcpy, browser AppleScript and `pmset`. Sell direct with
  Developer ID.
- **Bundling**: scrcpy is Apache 2.0 (fine). Check Google's platform-tools licence before redistributing `adb`.
- **Ringtone**: plays FaceTime's tone from a private framework path that may move; ship an original sound.

## Network

- Same Wi-Fi only (Bonjour + direct TCP). Client-isolated networks break everything. Plan item 5.

## Google Play review

- Likely fine with clear disclosure: notification listener, contacts, `connectedDevice` foreground service.
- Likely to draw questions: `READ_LOGS` and sensitive-notification access. Remove them from the Play build, or ship a
  separate direct-download "power" build.

## Works on any Android 13+ phone with macOS 26+

Notification mirroring + reply, per-app mute, call banner with caller info, file transfer both ways, Mac→phone
clipboard, phone→Mac clipboard via tap/share, battery + signal, ring phone, media controls, photo sync, links both ways,
battery alerts, Lock Mac, Mac status on the phone.
