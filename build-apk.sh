#!/usr/bin/env bash
set -euo pipefail

echo "=== Building Pro Cam Android APK ==="
if [ -x "./gradlew" ]; then
  ./gradlew assembleDebug
elif command -v gradle >/dev/null 2>&1; then
  gradle assembleDebug
else
  echo "Gradle not found in PATH."
  echo "Option 1: Open this folder in Android Studio -> Build -> Build APK(s)"
  echo "Option 2 (macOS): brew install gradle && ./build-apk.sh"
  echo "Option 3 (Zero install): Push this folder to GitHub -> Actions tab -> Download ProCam-v1.0.apk"
  exit 1
fi

APK_PATH="app/build/outputs/apk/debug/app-debug.apk"
if [ -f "$APK_PATH" ]; then
  cp "$APK_PATH" "./ProCam-v1.0.apk"
  echo ""
  echo "SUCCESS! Installable APK ready at: ./ProCam-v1.0.apk"
fi
