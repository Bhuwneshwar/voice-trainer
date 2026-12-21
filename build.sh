#!/data/user/0/ai.antigem/files/usr/bin/bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROOT_DIR="${SCRIPT_DIR/\/data\/user\/0\//\/data\/data\/}"

GRADLE_BIN="/root/.gradle/wrapper/dists/gradle-9.4.1-bin/arn2x92ynaizyzdaamcbpbhtj/gradle-9.4.1/bin/gradle"
AAPT2_ARM64="/data/data/ai.antigem/files/usr/bin/aapt2"
APKSIGNER="/root/android-sdk/build-tools/36.0.0/apksigner"

TASK="assembleDebug"
EXTRA_FLAGS=""
VERIFY_APK="app/build/outputs/apk/debug/app-debug.apk"

for arg in "$@"; do
  case "$arg" in
    --offline)
      EXTRA_FLAGS="$EXTRA_FLAGS --offline"
      ;;
    release)
      TASK="assembleRelease"
      VERIFY_APK="app/build/outputs/apk/release/app-release-unsigned.apk"
      ;;
    test)
      TASK="testDebugUnitTest"
      VERIFY_APK=""
      ;;
    *)
      echo "Unknown option: $arg"
      echo "Usage: ./build.sh [--offline] [test|release]"
      exit 1
      ;;
  esac
done

echo "Building Voice Trainer ($TASK) inside Ubuntu proot..."
proot-distro login ubuntu -- bash -lc "
  export ANDROID_HOME=/root/android-sdk
  cd \"$PROOT_DIR\"
  \"$GRADLE_BIN\" $TASK --no-daemon -Pandroid.aapt2FromMavenOverride=\"$AAPT2_ARM64\" $EXTRA_FLAGS
"

if [ -n "$VERIFY_APK" ] && [ -f "$SCRIPT_DIR/$VERIFY_APK" ]; then
  echo "APK generated: $SCRIPT_DIR/$VERIFY_APK"
  if [ "$TASK" = "assembleDebug" ]; then
    echo "Verifying debug APK signature..."
    proot-distro login ubuntu -- bash -lc "
      \"$APKSIGNER\" verify --verbose \"$PROOT_DIR/$VERIFY_APK\"
    "
    if [ -d "$HOME/storage/downloads" ]; then
      cp "$SCRIPT_DIR/$VERIFY_APK" "$HOME/storage/downloads/VoiceTrainer-debug.apk"
      echo "Copied to Downloads: $HOME/storage/downloads/VoiceTrainer-debug.apk"
    fi
  elif [ "$TASK" = "assembleRelease" ]; then
    SIGNED_RELEASE="app/build/outputs/apk/release/app-release.apk"
    KEYSTORE_PATH="${RELEASE_KEYSTORE_PATH:-/root/.android/debug.keystore}"
    KEYSTORE_PASS="${RELEASE_STORE_PASS:-android}"
    KEY_ALIAS="${RELEASE_KEY_ALIAS:-androiddebugkey}"
    KEY_PASS="${RELEASE_KEY_PASS:-android}"
    echo "Signing release APK with $KEYSTORE_PATH..."
    proot-distro login ubuntu -- bash -lc "
      \"$APKSIGNER\" sign \
        --ks \"$KEYSTORE_PATH\" \
        --ks-pass \"pass:$KEYSTORE_PASS\" \
        --ks-key-alias \"$KEY_ALIAS\" \
        --key-pass \"pass:$KEY_PASS\" \
        --out \"$PROOT_DIR/$SIGNED_RELEASE\" \
        \"$PROOT_DIR/$VERIFY_APK\" && \
      \"$APKSIGNER\" verify --verbose \"$PROOT_DIR/$SIGNED_RELEASE\"
    "
    if [ -d "$HOME/storage/downloads" ]; then
      cp "$SCRIPT_DIR/$SIGNED_RELEASE" "$HOME/storage/downloads/VoiceTrainer-release.apk"
      echo "Copied to Downloads: $HOME/storage/downloads/VoiceTrainer-release.apk"
    fi
  fi
fi
