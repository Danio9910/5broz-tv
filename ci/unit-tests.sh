#!/usr/bin/env bash
# Unit tests: remote tile geometry, channel matching, lineups, alert diff,
# Arabic errors. Paste-ready for CI (workflows cannot be pushed from the
# agent): add a step running ./ci/unit-tests.sh before assembleRelease.
set -euo pipefail
chmod +x ./gradlew
./gradlew :app:testDebugUnitTest --no-daemon
