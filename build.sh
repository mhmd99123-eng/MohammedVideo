#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
if [ ! -f private-signing.p12 ]; then
 echo 'Restore the original private-signing.p12 locally before creating an installable update.' >&2
 echo 'For compilation/tests without that key: ./gradlew :app:testDebugUnitTest :app:assembleDebug' >&2
 exit 1
fi
./gradlew :app:assembleRelease :app:testDebugUnitTest
