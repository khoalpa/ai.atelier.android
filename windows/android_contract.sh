#!/usr/bin/env bash
set -euo pipefail

bridge_dir="$(mktemp -d)"
python windows/test_mobile_bridge.py --fixture "$bridge_dir" >"$bridge_dir/invite" &
bridge_pid=$!
cleanup() {
    adb reverse --remove tcp:17443 || true
    kill "$bridge_pid" 2>/dev/null || true
}
trap cleanup EXIT

for attempt in {1..30}; do
    if test -s "$bridge_dir/invite"; then break; fi
    sleep 1
done
test -s "$bridge_dir/invite"
adb reverse tcp:17443 tcp:17443
bash ./gradlew --no-daemon :app:connectedDebugAndroidTest \
    "-Pandroid.testInstrumentationRunnerArguments.bridgeInvite=$(head -n 1 "$bridge_dir/invite")"

adb logcat -d -s AtelierBeta:I '*:S'
