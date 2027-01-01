#!/usr/bin/env bash
# One Shelf emulator-live proof (owner gate 2026-12-31).
# Boots a lean headless AVD (software emulation; no KVM here), installs
# the APK, drives the real UI via scripts/emulator_proof.py, and leaves
# live screenshots, a live recording, logcat, and results in evidence/.
# Usage: scripts/emulator-proof.sh [apk-path]
set -u
cd "$(dirname "$0")/.."
ROOT="$PWD"
APK="${1:-$ROOT/evidence/one-shelf-debug.apk}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/android-sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
EMU="$ANDROID_HOME/emulator/emulator"
ADB="$ANDROID_HOME/platform-tools/adb"
AVD_NAME="oneshelf"
AVD_DIR="$HOME/.android/avd/$AVD_NAME.avd"
SYSIMG_DIR="$ANDROID_HOME/system-images/android-35/google_apis_playstore/x86_64"

echo "== emulator proof =="
echo "APK: $APK"
sha256sum "$APK" || exit 1
"$EMU" -version 2>/dev/null | head -2
"$EMU" -accel-check || true

if [ ! -d "$SYSIMG_DIR" ]; then
  echo "FAIL: system image not installed at $SYSIMG_DIR"
  echo "Install: unzip x86_64-35_r09.zip into $ANDROID_HOME/system-images/android-35/google_apis_playstore/"
  exit 1
fi

# Lean AVD: low RAM, software GPU, no snapshots. Written directly so no
# avdmanager/license dance is needed; values mirror a small phone.
mkdir -p "$AVD_DIR"
cat > "$HOME/.android/avd/$AVD_NAME.ini" <<EOF
avd.ini.encoding=UTF-8
path=$AVD_DIR
path.rel=avd/$AVD_NAME.avd
target=android-35
EOF
cat > "$AVD_DIR/config.ini" <<EOF
AvdId=$AVD_NAME
PlayStore.enabled=true
abi.type=x86_64
avd.ini.displayname=One Shelf Proof
avd.ini.encoding=UTF-8
disk.dataPartition.size=6G
fastboot.chosenSnapshotFile=
fastboot.forceChosenSnapshotBoot=no
fastboot.forceColdBoot=yes
fastboot.forceFastBoot=no
hw.accelerometer=yes
hw.arc=false
hw.audioInput=yes
hw.audioOutput=yes
hw.battery=yes
hw.camera.back=virtualscene
hw.camera.front=emulated
hw.cpu.arch=x86_64
hw.cpu.ncore=2
hw.dPad=no
hw.device.hash2=MD5:00000000000000000000000000000000
hw.device.manufacturer=Google
hw.device.name=pixel_6
hw.gps=yes
hw.gpu.enabled=yes
hw.gpu.mode=swiftshader_indirect
hw.initialOrientation=portrait
hw.keyboard=yes
hw.lcd.density=420
hw.lcd.height=2400
hw.lcd.width=1080
hw.mainKeys=no
hw.ramSize=2048
hw.sdCard=yes
hw.sensors.orientation=yes
hw.sensors.proximity=yes
hw.trackBall=no
image.sysdir.1=system-images/android-35/google_apis_playstore/x86_64/
runtime.network.latency=none
runtime.network.speed=full
sdcard.size=512M
showDeviceFrame=no
skin.dynamic=yes
skin.name=1080x2400
skin.path=_no_skin
tag.display=Google Play
tag.displaynames=Google Play
tag.id=google_apis_playstore
tag.ids=google_apis_playstore
target=android-35
vm.heapSize=256
EOF

# Boot headless, software emulation. Slow is expected without KVM.
echo "booting emulator (software emulation, no KVM)..."
"$EMU" -avd "$AVD_NAME" -no-window -no-boot-anim -no-snapshot \
  -gpu swiftshader_indirect -memory 2048 -cores 2 \
  -netdelay none -netspeed full \
  > evidence/emulator-boot.log 2>&1 &
EMU_PID=$!
echo "emulator pid $EMU_PID; boot log evidence/emulator-boot.log"

cleanup() {
  "$ADB" emu kill >/dev/null 2>&1 || kill "$EMU_PID" >/dev/null 2>&1 || true
}
trap cleanup EXIT

"$ADB" wait-for-device
BOOT=""
for i in $(seq 1 240); do
  BOOT=$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')
  if [ "$BOOT" = "1" ]; then
    echo "boot completed after ~$((i * 5))s of polling"
    break
  fi
  if ! kill -0 "$EMU_PID" 2>/dev/null; then
    echo "FAIL: emulator process died during boot; last boot log lines:"
    tail -40 evidence/emulator-boot.log
    exit 1
  fi
  sleep 5
done
if [ "$BOOT" != "1" ]; then
  echo "FAIL: boot_completed not reached in 20 minutes; last boot log lines:"
  tail -40 evidence/emulator-boot.log
  exit 1
fi

"$ADB" shell getprop ro.build.version.release
"$ADB" shell getprop ro.product.cpu.abilist
python3 scripts/emulator_proof.py "$APK"
RESULT=$?
echo "emulator proof driver exit: $RESULT"
exit $RESULT
