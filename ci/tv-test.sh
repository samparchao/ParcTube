#!/usr/bin/env bash
# Drives ParcTube on the emulator with remote key presses. Output: ci-out/*.png, ci-out/*.txt
# YouTube refuses CI machines ("confirm you're not a bot"), so the player is tested with a
# public DASH test stream opened through the same UI ("test:<manifest>").
# Keys that belong together are sent in one `input keyevent` call: the emulator is slow and the
# controls hide after 5 s without input, as on the TV.
set -x
OUT=ci-out; mkdir -p $OUT
TEST="test:https://storage.googleapis.com/wvmedia/clear/h264/tears/tears.mpd"
n=0
shot() { n=$((n+1)); adb exec-out screencap -p > $OUT/$(printf %02d $n)-$1.png; echo "shot $n $1" >> $OUT/steps.txt; }
keys() { adb shell input keyevent "$@"; }
log() { echo "== $*" | tee -a $OUT/steps.txt; }
start() { adb shell am start -S -n com.parctube.app/.MainActivity "$@"; }

adb install -r app/build/outputs/apk/release/app-release.apk | tee $OUT/install.txt
adb logcat -c

log "Home (signed out)"
start; sleep 35; shot home

log "SABR: the app's SABR client against ci/fake_sabr_server.py (MP4, then WebM); seek forward and back"
python3 ci/fake_sabr_server.py 8765 ci/media > $OUT/fake-sabr.txt 2>&1 &
sleep 2
start -e video "sabrtest:http://10.0.2.2:8765" --el osdTimeoutMs 60000; sleep 20; shot sabr-mp4-playing
keys DPAD_CENTER; sleep 2; shot sabr-mp4-paused
keys DPAD_CENTER MEDIA_FAST_FORWARD MEDIA_FAST_FORWARD; sleep 6; shot sabr-mp4-after-seek
start -e video "sabrtest:http://10.0.2.2:8765#webm" --el osdTimeoutMs 60000; sleep 20; shot sabr-webm-playing
keys MEDIA_FAST_FORWARD MEDIA_FAST_FORWARD MEDIA_REWIND; sleep 6; shot sabr-webm-after-seek
adb logcat -d | grep -E "PTSABR|PTPLAY|FATAL" > $OUT/logcat-sabr.txt

log "Player with a test stream; controls hide by themselves"
start -e video "$TEST"; sleep 25; shot player-autohidden
log "Restart with a 60 s auto-hide: screenshots take seconds on this emulator"
start -e video "$TEST" --el osdTimeoutMs 60000; sleep 25
log "OK pauses (Pause is focused when the player opens)"
keys DPAD_CENTER; sleep 2; shot paused
keys DPAD_CENTER; sleep 2; shot playing-again
log "Right x11 to the last button (More), then Right wraps to Play"
keys DPAD_RIGHT DPAD_RIGHT DPAD_RIGHT DPAD_RIGHT DPAD_RIGHT DPAD_RIGHT DPAD_RIGHT DPAD_RIGHT DPAD_RIGHT DPAD_RIGHT DPAD_RIGHT; sleep 2; shot osd-last-control
keys DPAD_RIGHT; sleep 2; shot osd-wrapped-to-play
log "Video format: Play > Previous > Next > Like > Format, OK"
keys DPAD_RIGHT DPAD_RIGHT DPAD_RIGHT DPAD_RIGHT DPAD_CENTER; sleep 3; shot format-panel
log "Pick the 720p format (two rows down)"
keys DPAD_DOWN DPAD_DOWN DPAD_CENTER; sleep 4; shot format-picked
log "Format panel again: the picked one is marked and focused; Back closes it, focus back on the Format button"
keys DPAD_CENTER; sleep 3; shot format-panel-again
keys BACK; sleep 2; shot back-to-format-button
log "Speed: Right from Format, OK, pick 1.5x (two down from 1x)"
keys DPAD_RIGHT DPAD_CENTER; sleep 3; shot speed-panel
keys DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_CENTER; sleep 3; shot speed-picked
log "Menu > Video format, then Back steps out one level at a time"
keys MENU; sleep 3; shot more-panel
keys DPAD_CENTER; sleep 3; shot more-format-subpanel
keys BACK; sleep 2; shot back1-more-panel
keys BACK; sleep 2; shot back2-osd
keys BACK; sleep 2; shot back3-hidden
log "Down shows Up next"
keys DPAD_DOWN; sleep 3; shot up-next-row
keys DPAD_RIGHT DPAD_RIGHT; sleep 2; shot up-next-moved
keys BACK; sleep 2; shot back-closes-up-next
log "Back from hidden controls leaves the video; Home must still work"
keys BACK; sleep 2; shot controls-hidden
keys BACK; sleep 5; shot exited-to-home
keys DPAD_RIGHT DPAD_RIGHT; sleep 3; shot home-still-alive

log "NEW: More panel extras (repeat, zoom, volume boost, caption style)"
start -e video "$TEST" --el osdTimeoutMs 60000; sleep 20
keys MENU; sleep 3
keys DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN; sleep 2; shot more-panel-scrolled
keys DPAD_CENTER; sleep 2; shot repeat-panel
keys DPAD_DOWN DPAD_CENTER; sleep 2; shot repeat-one-picked
keys BACK; sleep 2
keys DPAD_DOWN DPAD_CENTER; sleep 2; shot zoom-panel
keys DPAD_DOWN DPAD_CENTER; sleep 3; shot zoom-fill-picked
keys DPAD_DOWN DPAD_CENTER; sleep 2; shot boost-panel
keys DPAD_DOWN DPAD_DOWN DPAD_CENTER; sleep 2; shot boost-200
keys DPAD_DOWN DPAD_CENTER; sleep 2; shot caption-style-panel
keys DPAD_CENTER DPAD_DOWN DPAD_CENTER DPAD_DOWN DPAD_CENTER; sleep 2; shot caption-style-changed
keys BACK BACK; sleep 2
log "NEW: remapped keys: Red = like, hold OK (controls hidden) = Up next"
keys BACK; sleep 2
keys PROG_RED; sleep 2; shot red-key-like
keys BACK; sleep 2; keys BACK; sleep 1
adb shell input keyevent --longpress DPAD_CENTER; sleep 3; shot hold-ok-up-next
log "NEW: card menu on Home (hold OK), channel groups page"
start; sleep 35
adb shell input keyevent --longpress DPAD_CENTER; sleep 3; shot card-menu
keys DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN; sleep 2; shot card-menu-moved
keys BACK; sleep 2
log "NEW: Notifications tab, Settings (accounts, phone & remote), Remote buttons, Link with TV code, Search voice button"
keys DPAD_LEFT; sleep 2; keys DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_CENTER; sleep 6; shot notifications-tab
keys DPAD_LEFT; sleep 2; keys DPAD_DOWN DPAD_DOWN DPAD_CENTER; sleep 4; shot settings-top
keys DPAD_RIGHT; sleep 1; keys DPAD_DOWN DPAD_DOWN DPAD_DOWN DPAD_DOWN; sleep 2; shot settings-phone-remote
keys DPAD_DOWN DPAD_DOWN; sleep 1; shot settings-remote-buttons-row
keys DPAD_CENTER; sleep 3; shot keymap-screen
keys DPAD_CENTER; sleep 2; shot keymap-changed
keys BACK; sleep 2
keys DPAD_UP DPAD_UP; sleep 1; keys DPAD_CENTER; sleep 8; shot link-tv-code
keys BACK; sleep 2
keys DPAD_LEFT; sleep 2; keys DPAD_UP DPAD_UP DPAD_UP DPAD_UP DPAD_CENTER; sleep 4; shot search-voice
keys BACK; sleep 2

adb logcat -d > $OUT/logcat-full.txt
grep -E "PTREMOTE|PTSABR|PTFMT|PTPLAY|AndroidRuntime: (FATAL|Process)|FATAL|ExoPlayerImpl" $OUT/logcat-full.txt > $OUT/logcat-player.txt
true
