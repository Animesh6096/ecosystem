#!/bin/sh -e
# Builds build/Ecosystem.app (ad-hoc signed, runs on this Mac only).
cd "$(dirname "$0")"
swift build -c release
A=build/Ecosystem.app
rm -rf $A && mkdir -p $A/Contents/MacOS
mkdir -p $A/Contents/Resources && cp AppIcon.icns $A/Contents/Resources/
cp .build/release/Eco $A/Contents/MacOS/ && cp Info.plist $A/Contents/
codesign -s - --force $A && echo "$PWD/$A"
