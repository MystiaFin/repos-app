adb install -r app/build/outputs/apk/release/app-release.apk
adb logcat -c
adb shell am start -W -n dev.repos.client/.MainActivity
sleep 15
adb logcat -d -s DEVICE AndroidRuntime libc DEBUG
