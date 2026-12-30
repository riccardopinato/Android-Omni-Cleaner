#!/usr/bin/env bash
set -Eeuo pipefail

# Every test runs on a disposable Android 35 emulator with synthetic assets.
# Zero executed, missing, failed, or unexpected counts never count as PASS.

APP_APK="app/build/outputs/apk/debug/app-debug.apk"
TEST_APK="app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
[[ -s "$APP_APK" && -s "$TEST_APK" ]] || { echo "TEST_APK_MISSING"; exit 2; }
adb install -r -t "$APP_APK"
adb install -r -t "$TEST_APK"
LOG="${RUNNER_TEMP:-/tmp}/omni-functional-matrix.txt"
: > "$LOG"

CASES=(
  'com.riccardopinato.omnicleaner.AppContractInstrumentedTest|4'
  'com.riccardopinato.omnicleaner.LocalizationInstrumentedTest|1'
  'com.riccardopinato.omnicleaner.ui.redesign.BentoQueueInstrumentedTest|2'
  'com.riccardopinato.omnicleaner.ui.redesign.StorageTreemapInstrumentedTest|2'
  'com.riccardopinato.omnicleaner.ui.redesign.BentoHomeNavigationInstrumentedTest#scanTilesAskBeforeStartingWithoutAccess|1'
  'com.riccardopinato.omnicleaner.ui.redesign.BentoHomeNavigationInstrumentedTest#allCardsOpenTheRealToolsAndBackRetainsScrollAcrossRecreation|1'
  'com.riccardopinato.omnicleaner.ManifestHardeningInstrumentedTest|1'
  'com.riccardopinato.omnicleaner.cleaner.FactoryPythonFixtureInstrumentedTest|1'
  'com.riccardopinato.omnicleaner.cleaner.SafeTrashStorageInstrumentedTest|2'
  'com.riccardopinato.omnicleaner.gallery.NativeVideoPlaybackInstrumentedTest|1'
  'com.riccardopinato.omnicleaner.gallery.GalleryTexturePlaybackInstrumentedTest|1'
  'com.riccardopinato.omnicleaner.gallery.GalleryPlaybackLifecycleInstrumentedTest|2'
  'com.riccardopinato.omnicleaner.monetization.PremiumCacheInstrumentedTest|1'
  'com.riccardopinato.omnicleaner.cleaner.BackgroundIndexRuntimeInstrumentedTest|2'
  'com.riccardopinato.omnicleaner.gallery.MediaTrashReadbackInstrumentedTest|2'
)

for spec in "${CASES[@]}"; do
  classname="${spec%|*}"
  expected="${spec##*|}"
  printf 'RUN_ANDROID_CLASS: %s expected=%s\n' "$classname" "$expected"
  appop_prepared=false
  if [[ "$classname" == *.BentoHomeNavigationInstrumentedTest#allCardsOpenTheRealToolsAndBackRetainsScrollAcrossRecreation ]]; then
    # AppOps updates can kill the Android process. Provision only on this
    # disposable emulator, before launching instrumentation, and restore after.
    adb shell am force-stop com.riccardopinato.omnicleaner.debug
    adb shell appops set com.riccardopinato.omnicleaner.debug MANAGE_EXTERNAL_STORAGE allow
    appop_prepared=true
    echo "OMNI_BENTO_TEST_APPOPS_PREPARED"
    adb shell appops get com.riccardopinato.omnicleaner.debug MANAGE_EXTERNAL_STORAGE
  fi
  status=0
  output="$(adb shell am instrument -w -e class "$classname" com.riccardopinato.omnicleaner.debug.test/androidx.test.runner.AndroidJUnitRunner 2>&1)" || status=$?
  printf '%s\n' "$output"
  if [[ "$appop_prepared" == true ]]; then
    adb shell am force-stop com.riccardopinato.omnicleaner.debug
    adb shell appops set com.riccardopinato.omnicleaner.debug MANAGE_EXTERNAL_STORAGE default
    echo "OMNI_BENTO_TEST_APPOPS_RESTORED"
    adb shell appops get com.riccardopinato.omnicleaner.debug MANAGE_EXTERNAL_STORAGE
  fi
  if (( status != 0 )); then
    printf 'FAIL_ANDROID_CLASS: %s (instrumentation failed)\n' "$classname" | tee -a "$LOG"
    adb logcat -d -s 'OMNI_BENTO_NAV:I' 'ActivityManager:W' 'AndroidRuntime:E' '*:S' || true
    adb logcat -d -b crash -t 120 || true
    exit 1
  fi
  if printf '%s\n' "$output" | grep -Fq "OK ($expected test"; then
    if [[ "$classname" == *.BentoHomeNavigationInstrumentedTest#* ]]; then
      proof="$(adb logcat -d -s 'OMNI_BENTO_NAV:I' '*:S')"
      if [[ "$classname" == *#scanTilesAskBeforeStartingWithoutAccess ]]; then
        [[ "$(grep -c 'PASS_PERMISSION_DISCLOSURE id=' <<< "$proof")" -eq 4 ]]
        printf '%s\n' "$proof" | grep 'PASS_PERMISSION_DISCLOSURE id=' | tee -a "$LOG"
      else
        [[ "$(grep -c 'PASS_CARD id=' <<< "$proof")" -eq 16 ]]
        printf '%s\n' "$proof" | grep 'PASS_CARD id=' | tee -a "$LOG"
      fi
    fi
    if [[ "$classname" == *.GalleryPlaybackLifecycleInstrumentedTest ]]; then
      lifecycle_proof="$(adb logcat -d -s 'OMNI_GALLERY_LIFECYCLE:I' '*:S')"
      printf '%s\n' "$lifecycle_proof" | grep -Eq 'PASS: movingPixels=[0-9]+ pausedPixels=[0-9]+ pausedDeltaMs=[0-9]+ backgroundPositionMs=[0-9]+ replacementUri=true surfacesDetached=2'
      printf '%s\n' "$lifecycle_proof" | tee -a "$LOG"
    fi
    printf 'PASS_ANDROID_CLASS: %s tests=%s\n' "$classname" "$expected" | tee -a "$LOG"
  else
    printf 'FAIL_ANDROID_CLASS: %s (missing or unexpected count)\n' "$classname" | tee -a "$LOG"
    adb logcat -d -s 'OMNI_BENTO_NAV:I' 'ActivityManager:W' 'AndroidRuntime:E' '*:S' || true
    adb logcat -d -b crash -t 120 || true
    exit 1
  fi
done

echo "ALL_ANDROID_CLASSES_EXECUTED_AND_VERIFIED" | tee -a "$LOG"
