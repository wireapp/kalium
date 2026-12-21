#!/usr/bin/env bash
# Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later
# Called by gradle-android-instrumented-tests-apksim.yml step "Run device tests on apksim".
# Reads: APKSIM_IMAGE.
set -euo pipefail

work=build/apksim
rm -rf "$work"
mkdir -p "$work/results"

# One apksim suite per module. A module's androidDeviceTest APK instruments itself,
# so apksim gets it as both the app and the test APK.
: > "$work/suites.txt"
while IFS= read -r -d '' apk; do
  module="${apk#./}"
  module="${module%%/build/outputs/*}"
  # Device tests come from commonTest and androidDeviceTest. Gradle skips a module with neither,
  # but apksim counts an APK without tests as a failed suite.
  if [[ -z "$(find "$module/src/commonTest" "$module/src/androidDeviceTest" -type f 2>/dev/null | head -n 1)" ]]; then
    echo "Skipping $module: no device test sources"
    continue
  fi
  name="${module//\//-}"
  cp "$apk" "$work/$name.apk"
  # The two largest suites get two processes each; the rest share the run's process budget.
  case "$module" in
    data/persistence | logic) shards=2 ;;
    *) shards=1 ;;
  esac
  echo "$name: $name.apk $name.apk --shards $shards" >> "$work/suites.txt"
done < <(find . -path ./build -prune -o -path '*/build/outputs/apk/*' -name '*.apk' -print0 | sort -z)

if [[ ! -s "$work/suites.txt" ]]; then
  echo "::error::No androidDeviceTest APKs found under */build/outputs/apk"
  exit 1
fi
cat "$work/suites.txt"

cd "$work"
# After "--", options for apksim itself. core-crypto's uniffi Cleaner calls apksim's
# android.system.SystemCleaner, which reads a JDK-internal package that is not exported by default.
docker run --rm --init -v "$PWD:/work" --entrypoint instrument.py "$APKSIM_IMAGE" \
  --suites suites.txt -j auto \
  --xml results/junit.xml \
  --bundles results/bundles \
  -- --jvm --add-exports=java.base/jdk.internal.ref=ALL-UNNAMED
