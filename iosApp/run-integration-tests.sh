#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
device=${1:-}
if [ -z "$device" ]; then
    devices=$(xcrun simctl list devices booted | sed -nE 's/.*\(([[:xdigit:]-]{36})\) \(Booted\).*/\1/p')
    case "$devices" in
        '') device=$(xcrun simctl create "Frame Keep Integration" com.apple.CoreSimulator.SimDeviceType.iPhone-17)
            trap 'xcrun simctl delete "$device"' EXIT
            xcrun simctl bootstatus "$device" -b ;;
        *'
'*) echo "Select a booted simulator with -PiosSimulator=<UDID>." >&2; exit 1 ;;
        *) device="$devices" ;;
    esac
fi
bundle=com.amarildo.framekeep.integration
destination="platform=iOS Simulator,id=$device"
mkdir -p build/ios-integration
logs=$(mktemp -d "build/ios-integration/run.XXXXXX")
echo "Xcode logs: $logs"
run_xcode() {
    xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosAppIntegrationTests \
        -destination "$destination" FRAMEKEEP_APP_ID="$bundle" \
        -derivedDataPath build/ios-integration/derived -parallel-testing-enabled NO "$@"
}
run_xcode build-for-testing > "$logs/build.log" 2>&1 || { tail -n 40 "$logs/build.log"; exit 1; }
xcrun simctl install "$device" build/ios-integration/derived/Build/Products/Debug-iphonesimulator/FrameKeep.app
data=$(xcrun simctl get_app_container "$device" "$bundle" data)
mkdir -p "$data/Library/Application Support"
cp test-fixtures/fixture.mp4 "$data/Library/Application Support/"
run_xcode test-without-building > "$logs/test.log" 2>&1 || { tail -n 50 "$logs/test.log"; exit 1; }
grep -E 'Test Case|TEST SUCCEEDED' "$logs/test.log"
python3 tests/smtp/run.py --platform ios --skip-build
