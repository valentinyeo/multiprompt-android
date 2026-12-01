#!/usr/bin/env bash
# Run one gh command and retry it when GitHub's API answers with a transient 5xx.
# A verified release must not be aborted by a single 502 from the Releases API.
set -uo pipefail

attempts="${GH_API_RETRY_ATTEMPTS:-3}"
delay="${GH_API_RETRY_DELAY_SECONDS:-10}"
log="$(mktemp)"
trap 'rm -f "$log"' EXIT

attempt=1
while true; do
  "$@" 2>&1 | tee "$log"
  status="${PIPESTATUS[0]}"

  if [[ "$status" -eq 0 ]]; then
    exit 0
  fi

  if ! grep -Eqi 'HTTP 5[0-9][0-9]|status code 5[0-9][0-9]|bad gateway|service unavailable|gateway timeout|internal server error' "$log"; then
    exit "$status"
  fi

  if [[ "$attempt" -ge "$attempts" ]]; then
    echo "gh-api-retry: gave up after $attempt attempts" >&2
    exit "$status"
  fi

  wait_seconds=$((delay * attempt))
  echo "gh-api-retry: transient GitHub API failure on attempt $attempt, retrying in ${wait_seconds}s" >&2
  sleep "$wait_seconds"
  attempt=$((attempt + 1))
done
