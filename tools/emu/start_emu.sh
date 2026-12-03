#!/bin/bash
# Starts the Android TV emulator used for screenshots (AVD "sammytv": android-28 TV x86, 1920x1080).
# Works without KVM (slow): software CPU and GPU. Boot takes 2-10 minutes.
export ANDROID_I_WANT_MY_TCG=yes ANDROID_SDK_ROOT=${ANDROID_SDK_ROOT:-/opt/android-sdk} ANDROID_HOME=${ANDROID_SDK_ROOT:-/opt/android-sdk}
nohup "$ANDROID_SDK_ROOT/emulator/emulator" -avd sammytv -no-window -no-audio -no-boot-anim -no-snapshot \
  -accel off -gpu swiftshader_indirect -memory 2048 -cores 4 -no-metrics > "${EMU_LOG:-emu.log}" 2>&1 &
echo "emulator pid $!"
