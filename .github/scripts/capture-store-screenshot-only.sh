#!/usr/bin/env bash
set -Eeuo pipefail
PKG='com.riccardopinato.omnicleaner.debug'
CLASS='com.riccardopinato.omnicleaner.StoreScreenshotInstrumentedTest'
RUNNER="$PKG.test/androidx.test.runner.AndroidJUnitRunner"
APP=app/build/outputs/apk/debug/app-debug.apk
TEST=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
NAMES=('01-home-it' '02-review-it' '03-duplicates-it' '04-gallery-it' '05-privacy-it')
OUT="$GITHUB_WORKSPACE/store-png"
LOG="$RUNNER_TEMP/store-screenshot-instrumentation-output.txt"
test -n "$RUNNER_TEMP" && test -n "$GITHUB_WORKSPACE"
test -s "$APP" && test -s "$TEST"
test ! -e "$OUT"
mkdir -p "$OUT"
# A failing capture never becomes an artifact (upload step only on success).
trap 'rm -f -- "$LOG"' EXIT
[[ "$(adb get-serialno)" == emulator-* ]]
[[ "$(adb shell getprop ro.boot.qemu | tr -d '\r')" == 1 || "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
offline_state() {
  local airplane wifi status
  airplane="$(adb shell settings get global airplane_mode_on | tr -d '\r')" || return 1
  wifi="$(adb shell settings get global wifi_on | tr -d '\r')" || return 1
  status="$(adb shell cmd wifi status | tr -d '\r')" || return 1
  [[ "$airplane" == 1 && ( "$wifi" == 0 || "$wifi" == 3 ) ]] && grep -Fxq 'Wifi is disabled' <<< "$status"
}
assert_offline() {
  local attempt
  adb shell cmd connectivity airplane-mode enable
  adb shell svc wifi disable
  for attempt in $(seq 1 30); do
    if offline_state; then return 0; fi
    if (( attempt % 10 == 0 )); then adb shell svc wifi disable; fi
    sleep 1
  done
  echo '::error::Emulator offline state not confirmed'
  return 1
}
assert_offline
adb shell wm size 1080x1920
adb shell wm density 400
adb shell settings put system font_scale 1.0
adb shell wm size | tr -d '\r' | tail -n 1 | grep -Fxq 'Override size: 1080x1920'
adb shell wm density | tr -d '\r' | tail -n 1 | grep -Fxq 'Override density: 400'
test "$(adb shell settings get system font_scale | tr -d '\r')" = 1.0
# No account, no secrets, no fixture PIN or injected protected state.
installed="$(adb shell pm list packages | tr -d '\r')"
if grep -Fxq "package:$PKG" <<< "$installed"; then
  echo '::error::Application already present; refusing screenshot run on nonfresh emulator'
  exit 1
fi
adb install "$APP" >/dev/null
offline_state || { echo '::error::Network state changed after app install'; exit 1; }
adb install -t "$TEST" >/dev/null
offline_state || { echo '::error::Network state changed after test install'; exit 1; }
adb shell cmd locale set-app-locales "$PKG" --user 0 --locales it
adb shell cmd locale get-app-locales "$PKG" --user 0 | grep -Fq '[it]'
# Existing native UI tests and exact visual route use this app-op only on
# disposable emulators. Set it before target process launch; never real device.
adb shell appops set "$PKG" MANAGE_EXTERNAL_STORAGE allow
adb shell cmd uimode night no
offline_state || { echo '::error::Network state changed during preparation'; exit 1; }

adb shell pm list instrumentation | tr -d '\r' | grep -Fxq "instrumentation:$RUNNER (target=$PKG)"
# Keep instrumentation text private even on errors; do not dump logcat/XML.
if ! adb shell am instrument -w -e class "$CLASS" "$RUNNER" > "$LOG" 2>&1; then
  echo '::error::Store screenshot instrumentation process failed'
  exit 1
fi
offline_state || { echo '::error::Network state changed during instrumentation'; exit 1; }
# ADB may exit zero on Android instrumentation failure: exact success + exclusion.
tr -d '\r' < "$LOG" | grep -Fxc 'OK (1 test)' | grep -Fxq 1
if grep -Eiq 'FAILURES!!!|INSTRUMENTATION_(FAILED|ABORTED)|shortMsg=|Process crashed|OK \(0 tests\)|AssumptionViolatedException' "$LOG"; then
  echo '::error::Store screenshot test failed or skipped'
  exit 1
fi
offline_state || { echo '::error::Network state not confirmed before extraction'; exit 1; }
for name in "${NAMES[@]}"; do
  adb exec-out run-as "$PKG" cat "files/store-screens/$name.png" > "$OUT/$name.png"
done
# No extras are allowed either in app filesDir or the upload directory.
actual="$(adb exec-out run-as "$PKG" ls -1 files/store-screens | tr -d '\r' | LC_ALL=C sort)"
expected="$(printf '%s.png\n' "${NAMES[@]}" | LC_ALL=C sort)"
test "$actual" = "$expected"
python3 - "$OUT" "${NAMES[@]}" <<'PY'
from pathlib import Path
import hashlib, struct, sys, zlib
root = Path(sys.argv[1])
expected = {n+".png" for n in sys.argv[2:]}
assert len(expected) == 5 and {p.name for p in root.iterdir()} == expected
for name in sorted(expected):
    p = root/name
    assert p.is_file() and not p.is_symlink() and 0 < p.stat().st_size <= 8*1024**2
    b = p.read_bytes()
    assert b[:8] == b'\x89PNG\r\n\x1a\n'
    offset = 8; seen = []; idats = []; channels = None
    while offset < len(b):
        assert offset+12 <= len(b)
        n = struct.unpack_from('>I', b, offset)[0]
        end = offset+n+12
        assert end <= len(b)
        kind = b[offset+4:offset+8]
        payload = b[offset+8:end-4]
        # Fail closed on arbitrary ancillary text, EXIF, ICC/profile, private chunks.
        # Safe fixed-length colour/physical metadata only; preserve IDAT bytes.
        assert kind in {b'IHDR',b'IDAT',b'IEND',b'sRGB',b'gAMA',b'cHRM',b'sBIT',b'pHYs'}
        ancillary_lengths = {b'sRGB':1,b'gAMA':4,b'cHRM':32,b'pHYs':9}
        if kind in ancillary_lengths: assert n == ancillary_lengths[kind] and kind not in seen
        if kind == b'sBIT': assert n == channels and kind not in seen
        assert zlib.crc32(kind+payload)&0xffffffff == struct.unpack_from('>I',b,end-4)[0]
        if kind == b'IHDR':
            assert not seen and n == 13
            w,h,d,c,comp,filt,interlace = struct.unpack('>IIBBBBB',payload)
            assert (w,h,d,comp,filt,interlace) == (1080,1920,8,0,0,0) and c in (2,6)
            channels = 3 if c == 2 else 4
        if kind == b'IDAT': idats.append(payload)
        if kind == b'IEND': assert n == 0 and end == len(b)
        seen.append(kind); offset=end
    assert seen[0] == b'IHDR' and seen[-1] == b'IEND' and idats and channels
    stride = 1080*channels+1; limit = stride*1920
    dec = zlib.decompressobj()
    raw = dec.decompress(b''.join(idats),limit+1)
    assert len(raw) == limit and dec.eof and not dec.unconsumed_tail and not dec.unused_data
    assert all(raw[i] <= 4 for i in range(0,limit,stride))
    print(name, hashlib.sha256(b).hexdigest())
PY
