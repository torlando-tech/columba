#!/usr/bin/env bash
# Run on a fresh Android 12 emulator. Verify every DEX without installing,
# signing, or starting the app. A normal install can defer errors until use.
set -euo pipefail

if (( $# == 0 )); then
    echo "Usage: $0 APK [APK ...]" >&2
    exit 2
fi

for apk in "$@"; do
    echo "Verifying $apk with Android 12 ART"
    test -f "$apk" || { echo "Missing APK: $apk" >&2; exit 1; }
    remote=$(adb shell mktemp -d /data/local/tmp/columba.XXXXXXXX)
    [[ $remote =~ ^/data/local/tmp/columba[.][a-zA-Z0-9]+$ ]] || exit 1
    trap 'adb shell rm -rf "$remote" || true' EXIT
    adb push "$apk" "$remote/base.apk"
    # Soft failures (e.g. optional platform APIs) are expected. Hard failures
    # like #1655 must propagate to CI even when the class is never opened.
    if ! adb shell /apex/com.android.art/bin/dex2oat64 \
        --dex-file="$remote/base.apk" --oat-file="$remote/base.odex" \
        --compiler-filter=verify --abort-on-hard-verifier-error; then
        # dex2oat writes the method, register and expected type to logcat.
        adb logcat -d -t 3000 | grep -Ei 'dex2oat|verification error|verifier rejected' || true
        echo "ART verification failed for $apk" >&2
        exit 1
    fi
    adb shell rm -rf "$remote"
    trap - EXIT
done
