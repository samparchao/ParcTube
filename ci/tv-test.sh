#!/usr/bin/env bash
# Drives ParcTube on the emulator with remote key presses. Output: ci-out/*.png, ci-out/*.txt
# YouTube refuses CI machines ("confirm you're not a bot"), so the player is tested with a
# public DASH test stream opened through the same UI ("test:<manifest>").
set -x
OUT=ci-out; mkdir -p $OUT
TEST="test:https://storage.googleapis.com/wvmedia/clear/h264/tears/tears.mpd"
n=0
shot() { n=$((n+1)); adb exec-out screencap -p > $OUT/$(printf %02d $n)-$1.png; echo "shot $n $1" >> $OUT/steps.txt; }
key() { adb shell input keyevent "$1"; sleep "${2:-2}"; }
log() { echo "== $*" | tee -a $OUT/steps.txt; }
start() { adb shell am start -S -n com.parctube.app/.MainActivity "$@"; }

adb install -r app/build/outputs/apk/release/app-release.apk | tee $OUT/install.txt
adb logcat -c

log "Home (signed out)"
start; sleep 35; shot home

log "Player with a test stream"
start -e video "$TEST"; sleep 30; shot player-osd-start
sleep 9; shot player-osd-autohidden
key DPAD_CENTER 3; shot osd-focus-play
for i in 1 2 3 4 5 6 7 8 9 10 11 12; do key DPAD_RIGHT 1; done
shot osd-last-control
key DPAD_RIGHT 2; shot osd-wrapped-to-play
log "Video format panel (Play, Previous, Next, Like, Format)"
for i in 1 2 3 4; do key DPAD_RIGHT 1; done
shot osd-format-button
key DPAD_CENTER 3; shot format-panel
key DPAD_DOWN 1; key DPAD_DOWN 1; key DPAD_CENTER 4; shot format-picked
log "Back from the control row hides controls; Back again exits? (should not, first check auto-hide guard)"
key DPAD_CENTER 2
log "Menu > Video format, then Back steps out one level at a time"
key MENU 3; shot more-panel
key DPAD_CENTER 3; shot more-format-subpanel
key BACK 3; shot back1-more-panel
key BACK 3; shot back2-osd
key BACK 3; shot back3-hidden
log "Down shows Up next"
key DPAD_DOWN 4; shot up-next-row
key BACK 3; shot back-closes-up-next
log "Auto-hide guard: wait for the controls to hide, Back right away must not exit"
sleep 7; key BACK 3; shot guard-still-in-player
key BACK 4; shot exited-to-home

adb logcat -d > $OUT/logcat-full.txt
grep -E "PTFMT|PTPLAY|AndroidRuntime: (FATAL|Process)|FATAL|ExoPlayerImpl" $OUT/logcat-full.txt > $OUT/logcat-player.txt
true
