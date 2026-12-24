#!/usr/bin/env bash
# Builds "IPS2 for Infinix", this ARMSX2 for the Infinix GT 30 5G (Dimensity 7400: Cortex-A78/A55, Mali-G615 MC2; Android 15).
#
#   KEYSTORE=<file> KEYSTORE_PASS=<password> tools/build-ips2.sh <version code> <output.apk>
#
# It installs beside the official ARMSX2 (its own application id) and takes neither its updates nor
# its crash reports, since both belong to the upstream build. Every build must be signed with the
# same KEYSTORE: Android refuses an update signed with another key, and removing the app to get
# round that removes its memory cards as well.
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$PWD"
VC="${1:?version code}"; OUT="${2:?output apk}"
: "${KEYSTORE:?}" "${KEYSTORE_PASS:?}" "${ANDROID_HOME:?}"
export KEYSTORE_PASS
VN="${VERSION_NAME:-3.0.5-ips2.$VC}"

# The Mali driver, as its authors released it.
DRIVER_TAG=v0.7.3
DRIVER_ZIP=malisx2-0.7.3-f9d671ef62.zip
DRIVER_SHA=27ad8a34f0775dad70915b18e546a6a92c82167d1e2bf05060c1ca965675aea2
DRIVER="app/src/main/assets/drivers/$DRIVER_TAG/$DRIVER_ZIP"
if [[ ! -f "$DRIVER" ]]; then
	mkdir -p "$(dirname "$DRIVER")"
	curl -fL --retry 3 -o "$DRIVER.part" "https://github.com/bmdhacks/malisx2/releases/download/$DRIVER_TAG/$DRIVER_ZIP"
	mv "$DRIVER.part" "$DRIVER"
fi
sha() { if command -v sha256sum >/dev/null; then sha256sum "$1"; else shasum -a 256 "$1"; fi | cut -d' ' -f1; }
[[ "$(sha "$DRIVER")" == "$DRIVER_SHA" ]] || { echo "FATAL: $DRIVER is not the expected file" >&2; exit 1; }

# The shader compiler's own sources are fetched, not committed.
SHADERC=app/src/main/cpp/3rdparty/shaderc
[[ -d "$SHADERC/third_party/spirv-tools/source" ]] || python3 "$SHADERC/utils/git-sync-deps"
rustup target add aarch64-linux-android

# The CPU flags are upstream's Android 15 tier, tuned for the A78 cores the emulator runs on.
./gradlew --console=plain :app:assembleGithubRelease \
	-Parmsx2.minSdk=35 -Parmsx2.march=armv8.2-a+fp16+dotprod -Parmsx2.marchExtra=-mtune=cortex-a78 \
	-Parmsx2.pgo=optimize -Parmsx2.pgoProfile="$ROOT/pgo/armsx2.profdata" \
	-Parmsx2.applicationId=com.ips2.infinix -Parmsx2.appLabel="IPS2 for Infinix" -Parmsx2.brand="IPS2 for Infinix" \
	-Parmsx2.upstreamServices=false -Parmsx2.versionCode="$VC" -Parmsx2.versionName="$VN"

BT="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)"
BUILT=app/build/outputs/apk/github/release/app-github-release.apk
WORK="$(mktemp -d)"; trap 'rm -rf "$WORK"' EXIT
"$BT/zipalign" -f -P 16 4 "$BUILT" "$WORK/aligned.apk"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass env:KEYSTORE_PASS --out "$OUT" "$WORK/aligned.apk"

"$BT/zipalign" -c -P 16 4 "$OUT"
"$BT/apksigner" verify --min-sdk-version 35 --print-certs "$OUT" | grep SHA-256
LIST="$(unzip -l "$OUT")"
for f in lib/arm64-v8a/libemucore.so "assets/drivers/$DRIVER_TAG/$DRIVER_ZIP"; do
	[[ "$LIST" == *"$f"* ]] || { echo "FATAL: $f is not in the APK" >&2; exit 1; }
done
"$BT/aapt2" dump badging "$OUT" | grep -E "^package|^application-label:|^minSdk|^targetSdk|^native-code"
echo "OUTPUT: $OUT ($(sha "$OUT"))"
