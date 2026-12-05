#!/bin/sh -e
# Build, install on the USB/wireless-adb phone, and restore auto clipboard.
# A reinstall silently loses system-log visibility (auto clipboard needs it); revoke+grant brings it back.
cd "$(dirname "$0")"
export ANDROID_SERIAL=${ANDROID_SERIAL:-$(adb devices | awk 'NR==2{print $1}')} # USB and Wi-Fi (mirroring) both show the phone; use one
JAVA_HOME=${JAVA_HOME:-/opt/homebrew/opt/openjdk@21} gradle -q assembleDebug
adb install -r build/outputs/apk/debug/Ecosystem-debug.apk
adb shell pm revoke dev.animesh.eco android.permission.READ_LOGS
adb shell pm grant dev.animesh.eco android.permission.READ_LOGS
adb shell appops set dev.animesh.eco SYSTEM_ALERT_WINDOW allow
adb shell appops set dev.animesh.eco MANAGE_EXTERNAL_STORAGE allow # phone file browser on the Mac
adb shell appops set dev.animesh.eco RECEIVE_SENSITIVE_NOTIFICATIONS allow # Android hides one-time codes from listeners otherwise
adb shell appops set dev.animesh.eco MANAGE_ONGOING_CALLS allow # Telecom binds Calls.kt: answer/end/hold/keypad with any dialer
adb shell pm grant dev.animesh.eco android.permission.WRITE_SECURE_SETTINGS # WirelessAdb.kt: wireless debugging back on after reboots
# Auto clipboard trigger that survives reboots (ClipWatch.kt): enable the accessibility service, keeping any others.
S=dev.animesh.eco/dev.eco.ClipWatch; L=$(adb shell settings get secure enabled_accessibility_services | tr -d '\r')
case "$L" in *$S*) ;; null|"") adb shell settings put secure enabled_accessibility_services $S ;; *) adb shell settings put secure enabled_accessibility_services "$L:$S" ;; esac
adb shell settings put secure accessibility_enabled 1
adb shell am start -n dev.animesh.eco/dev.eco.Main >/dev/null
