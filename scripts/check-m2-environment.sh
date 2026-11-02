#!/usr/bin/env sh
# Read-only preflight. --build additionally runs the repository Maven verify.
set -u

run_build=0
case "${1-}" in
  "") ;;
  --build) run_build=1 ;;
  *) printf 'Usage: %s [--build]\n' "$0" >&2; exit 2 ;;
esac

repo_root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd) || exit 1
cd "$repo_root" || exit 1
failed=0

if command -v java >/dev/null 2>&1; then
  java_output=$(java -version 2>&1)
  printf '%s\n' "$java_output"
  if ! printf '%s\n' "$java_output" | head -n 1 | grep -Eq 'version "17([."]|$)'; then
    printf 'FAIL: Java 17 is required by AGENTS.md.\n' >&2
    failed=1
  fi
else
  printf 'FAIL: java is not on PATH.\n' >&2
  failed=1
fi

if [ ! -f ./mvnw ]; then
  printf 'FAIL: Maven wrapper is missing.\n' >&2
  failed=1
elif LC_ALL=C grep -q "$(printf '\r')" ./mvnw; then
  printf 'FAIL: mvnw contains CRLF. Restore LF according to .gitattributes.\n' >&2
  failed=1
else
  printf 'OK: Maven wrapper uses LF.\n'
fi

if command -v docker >/dev/null 2>&1; then
  if ! docker version; then
    printf 'FAIL: Docker daemon is unavailable.\n' >&2
    failed=1
  fi
  if ! docker compose version; then
    printf 'FAIL: Docker Compose v2 is unavailable.\n' >&2
    failed=1
  elif ! docker compose -f deploy/compose.local.yml config --quiet; then
    printf 'FAIL: local Compose configuration is invalid.\n' >&2
    failed=1
  fi
else
  printf 'FAIL: docker is not on PATH; real MySQL/Testcontainers checks are blocked.\n' >&2
  failed=1
fi

if [ "$failed" -ne 0 ]; then
  printf 'Preflight failed. No services were started and no tests were skipped to report success.\n' >&2
  exit 1
fi
if [ "$run_build" -eq 1 ]; then
  exec sh ./mvnw -B -ntp verify
fi
printf 'Preflight passed. Run sh scripts/check-m2-environment.sh --build for Maven verify.\n'
