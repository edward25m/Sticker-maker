#!/bin/bash
# Installs the app on the emulator, runs the tests and collects pictures and stickers they made.
mkdir -p results
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
adb install -r android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w com.edward.stickermaker.test/androidx.test.runner.AndroidJUnitRunner | tee results/tests.txt
adb logcat -d > results/full.txt
adb logcat -d -s STICKERTEST StickerMaker AndroidRuntime | tee results/log.txt
adb pull /sdcard/Android/data/com.edward.stickermaker/files/out results/ || true
grep -q "^OK (" results/tests.txt
