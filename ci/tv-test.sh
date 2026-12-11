#!/usr/bin/env bash
# Drives ParcTube on the emulator with remote key presses. Output: ci-out/*.png, ci-out/*.txt
set -x
OUT=ci-out; mkdir -p $OUT
VIDEO=${VIDEO:-aqz-KE-bpKQ}   # Big Buck Bunny (Blender), 4K/60 with many formats
shot() { adb exec-out screencap -p > $OUT/$1.png; }
key() { adb shell input keyevent "$1"; sleep "${2:-2}"; }
log() { echo "== $*" | tee -a $OUT/steps.txt; }

adb install -r app/build/outputs/apk/release/app-release.apk | tee $OUT/install.txt
adb logcat -c
adb shell getprop ro.build.version.release > $OUT/device.txt

log "open video directly"
T0=$(date +%s)
adb shell am start -n com.parctube.app/.MainActivity -e video $VIDEO
sleep 25; shot 01-player-25s
sleep 20; shot 02-player-45s
log "OK shows controls"
key DPAD_CENTER 4; shot 03-osd
log "Right along the control row"
for i in 1 2 3 4 5 6 7 8 9 10; do key DPAD_RIGHT 1; done
shot 04-osd-last-control
log "Menu opens quick settings"
key MENU 4; shot 05-quick-settings
log "Back closes the panel only"
key BACK 4; shot 06-after-back-1
log "Back again hides controls"
key BACK 4; shot 07-after-back-2
log "Back again exits"
key BACK 5; shot 08-after-back-3

adb logcat -d > $OUT/logcat-full.txt
grep -E "PTFMT|PTPLAY|AndroidRuntime|ExoPlayerImpl|MediaCodec.*rror" $OUT/logcat-full.txt > $OUT/logcat-player.txt
true
