#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/session-rows
run_rows() {
  local phase=$1 status=0 result
  rm -rf app/build/outputs/connected_android_test_additional_output app/build/outputs/androidTest-results/connected
  "${GRADLE:-gradle}" --no-daemon connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=${2:-dev.multiprompt.companion.ui.SessionRowsTest}" > "build/session-rows/$phase.log" 2>&1 || status=$?
  cat "build/session-rows/$phase.log"
  result=$(find app/build/outputs -type d -name session-rows -print -quit)
  test -n "$result"
  mkdir -p "build/session-rows/$phase"
  cp "$result"/* "build/session-rows/$phase/"
  return "$status"
}
run_rows after
test "$(find build/session-rows/after -name '*.png' | wc -l)" -eq 11
test -s build/session-rows/after/photo-before.png
test -s build/session-rows/after/photo-after.png
grep -F 'FAVORITE_ACTIONS_OK:' build/session-rows/after/favorite-actions.txt
echo SESSION_ROWS_EMULATOR_OK
