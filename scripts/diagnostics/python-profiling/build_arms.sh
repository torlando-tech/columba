#!/bin/bash
#
# Build and dev-sign the plan-18 comparison arms on a disposable profile.
# docs/battery-plans/18-diagnostics.md — safe comparison preparation.
#
# Reproducibility requirements enforced here:
#   - SENTRY_AUTH_TOKEN, KEYSTORE_FILE, KEYSTORE_PASSWORD, KEY_ALIAS and
#     KEY_PASSWORD are unset for every invocation, so no mapping/symbol
#     upload task can run and release signing falls back to unsigned APKs
#     that only this script's apksigner step (development keystore) signs.
#   - The sentry arm is built with SENTRY_DSN unset: the packaged DSN is
#     empty, so the SDK never initializes and no network ingestion happens.
#   - Release-like arms keep representative optimization settings
#     (minify enabled) and are signed only with the development keystore.
#
# Usage:
#   scripts/diagnostics/python-profiling/build_arms.sh [out-dir]
#
# Output: <out-dir>/manifest.json with per-arm APK path, sha256, package and
# versionName (via aapt), plus the raw gradle log proving no upload task ran.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "$0")/../../.." && pwd)"
OUT="${1:-/tmp/columba-18-arms}"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}"
BT="$(ls -d "$SDK"/build-tools/* | tail -1)"
AAPT="$BT/aapt"
APKSIGNER="$BT/apksigner"
DEBUG_KS="${DEBUG_KS:-$HOME/.android/debug.keystore}"

# Env hygiene: release-like tasks must never see production signing inputs or
# an upload-capable token. Unset them in this process before invoking Gradle,
# including SENTRY_DSN: the sentry arm must embed an empty DSN regardless of
# host settings (the arm's runtime state is asserted during provisioning).
unset SENTRY_AUTH_TOKEN SENTRY_ORG SENTRY_PROJECT SENTRY_DSN || true
unset KEYSTORE_FILE KEYSTORE_PASSWORD KEY_ALIAS KEY_PASSWORD || true

mkdir -p "$OUT"
LOG="$OUT/gradle-build.log"
cd "$REPO_ROOT"

echo "[1/4] Building arm variants (no upload token, no signing inputs)" | tee "$LOG"
# The noSentry python debug arm is the phase-10 baseline; the release-like
# arms keep isMinifyEnabled=true. Assemble does not depend on lintVital, so
# no lint exclusion is needed.
./gradlew \
  :app:assembleNoSentryPythonBackendDebug \
  :app:assembleNoSentryPythonBackendRelease \
  :app:assembleSentryPythonBackendRelease \
  :app:assembleNoSentryKotlinBackendRelease \
  -x :app:uploadSentryProguardMappingsSentryPythonBackendRelease \
  2>&1 | tee -a "$LOG"

echo "[2/4] Verifying no symbol/mapping upload task ran" | tee -a "$LOG"
# The Sentry Gradle plugin creates upload tasks only for the sentry flavor;
# autoInstallation is disabled and noSentry variants are ignored in
# app/build.gradle.kts. The mapping upload task is excluded explicitly (-x)
# because with SENTRY_AUTH_TOKEN unset it still attempts a 401-rejected
# network request; the exclusion keeps the whole build egress-free. Native
# symbol and source-context uploads are disabled by configuration
# (autoUploadNativeSymbols=false, autoUploadSourceContext=false).
if grep -iE "^> Task :app:.*upload" "$LOG"; then
  echo "FAIL: an upload task ran" | tee -a "$LOG"
  exit 1
fi
# Configuration-phase evidence lives on info level: capture one --info pass
# (tasks are up-to-date, so this is cheap) and record the plugin's own
# "won't be executed" lines for native symbols.
./gradlew :app:assembleSentryPythonBackendRelease \
  -x :app:uploadSentryProguardMappingsSentryPythonBackendRelease \
  --info 2>&1 | tee -a "$LOG"
if grep -qE "uploadSentryNativeSymbols won't be executed" "$LOG"; then
  echo "OK: native symbol uploads disabled by configuration" | tee -a "$LOG"
else
  echo "FAIL: native symbol upload disable evidence missing" | tee -a "$LOG"
  exit 1
fi
if grep -iE "Failed to execute sentry-cli info|Invalid token" "$LOG"; then
  echo "NOTE: the plugin's configuration-phase sentry-cli info check also ran" \
       "and was rejected (401, no credentials); it uploads no data." | tee -a "$LOG"
fi
# Belt and suspenders: the CLI cannot authenticate without host credentials.
if [ -e "$HOME/.sentryclirc" ] || [ -d "$HOME/.config/sentry" ]; then
  echo "FAIL: host sentry credentials present; refusing to build the sentry arm" | tee -a "$LOG"
  exit 1
fi
echo "OK: no upload tasks in the recorded task list; no host credentials" | tee -a "$LOG"

echo "[3/4] Signing release-like arms with the development keystore" | tee -a "$LOG"
sign_release() {  # $1 flavorDir  $2 apkName  $3 outName
  local src="app/build/outputs/apk/$1/release/$2-unsigned.apk"
  [ -f "$src" ] || { echo "missing $src"; exit 1; }
  "$APKSIGNER" sign --ks "$DEBUG_KS" --ks-pass pass:android --key-pass pass:android \
    --in "$src" --out "$OUT/$3" >> "$LOG" 2>&1
  "$APKSIGNER" verify "$OUT/$3" >> "$LOG" 2>&1
}
sign_release noSentryPythonBackend app-noSentry-pythonBackend-x86_64-release \
  app-noSentry-pythonBackend-x86_64-release.apk
sign_release sentryPythonBackend app-sentry-pythonBackend-x86_64-release \
  app-sentry-pythonBackend-x86_64-release.apk
sign_release noSentryKotlinBackend app-noSentry-kotlinBackend-x86_64-release \
  app-noSentry-kotlinBackend-x86_64-release.apk

echo "[4/4] Recording the variant manifest" | tee -a "$LOG"
DEBUG_APK="app/build/outputs/apk/noSentryPythonBackend/debug/app-noSentry-pythonBackend-x86_64-debug.apk"
cp "$DEBUG_APK" "$OUT/app-noSentry-pythonBackend-x86_64-debug.apk"

python3 - "$OUT" "$BT" <<'EOF'
import hashlib, json, re, subprocess, sys
from pathlib import Path

out = Path(sys.argv[1])
aapt = Path(sys.argv[2]) / "aapt"
apks = {
    "noSentry-python-debug": "app-noSentry-pythonBackend-x86_64-debug.apk",
    "noSentry-python-release": "app-noSentry-pythonBackend-x86_64-release.apk",
    "sentry-python-release": "app-sentry-pythonBackend-x86_64-release.apk",
    "noSentry-kotlin-release": "app-noSentry-kotlinBackend-x86_64-release.apk",
}
manifest = {}
for arm, name in apks.items():
    path = out / name
    digest = hashlib.sha256(path.read_bytes()).hexdigest()
    badging = subprocess.run([str(aapt), "dump", "badging", str(path)],
                             capture_output=True, text=True).stdout
    package = re.search(r"package: name='([^']+)'", badging).group(1)
    version = re.search(r"versionName='([^']+)'", badging).group(1)
    manifest[arm] = {"apk": str(path), "sha256": digest, "package": package,
                     "versionName": version}
(out / "manifest.json").write_text(json.dumps(manifest, indent=2))
print(json.dumps(manifest, indent=2))
EOF
echo "Manifest recorded to $OUT/manifest.json" | tee -a "$LOG"
