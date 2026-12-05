#!/bin/sh -e
# Builds build/Ecosystem.app (signed with the self-signed "Ecosystem Dev" certificate, else ad-hoc).
cd "$(dirname "$0")"
swift build -c release
A=build/Ecosystem.app
rm -rf $A && mkdir -p $A/Contents/MacOS
mkdir -p $A/Contents/Resources && cp AppIcon.icns $A/Contents/Resources/
cp .build/release/Eco $A/Contents/MacOS/ && cp Info.plist $A/Contents/
# Stable self-signed identity (login keychain) so macOS keeps permissions across rebuilds; ad-hoc where it doesn't exist.
ID="Ecosystem Dev"; security find-identity -p codesigning | grep -q "\"$ID\"" || ID=-
codesign -s "$ID" --force $A && echo "$PWD/$A"
