#!/usr/bin/env bash
set -euo pipefail

package=${1:-org.cismypa.gpxpoienricher}
activity="$package/com.gpxpoienricher.MainActivity"
sim_dialog='com.android.settings/.sim.SimDialogActivity'

started_at=$(adb shell 'date "+%m-%d %H:%M:%S.000"')
for attempt in 1 2; do
    launch_result=$(adb shell am start -S -W -n "$activity")
    printf '%s\n' "$launch_result"

    # am start can report success before a startup crash reaches the log.
    sleep 5
    crash=$(adb logcat -b crash -v threadtime -d -T "$started_at" |
        awk -v package="$package" '
            index($0, "Process: " package ", PID:") { pid = $3 }
            pid && $3 == pid && $6 == "AndroidRuntime:" { print }
        ')
    if [[ -n "$crash" ]]; then
        printf 'Release app crashed during startup\n%s\n' "$crash" >&2
        exit 1
    fi

    if [[ "$launch_result" != *"Status: ok"* ]] || ! adb shell pidof "$package"; then
        echo "Release app failed to start" >&2
        exit 1
    fi

    resumed=$(adb shell dumpsys activity activities | awk '/mResumedActivity|topResumedActivity/')
    if [[ "$resumed" == *"$activity "* ]]; then
        printf 'Release cold launch passed\n%s\n' "$resumed"
        exit 0
    fi

    # The emulator can show a SIM selection dialog after boot and take focus.
    if [[ "$attempt" == 1 && "$resumed" == *"$sim_dialog "* ]]; then
        echo 'Dismissing the Android SIM dialog and retrying the cold launch'
        adb shell input keyevent KEYCODE_BACK
    else
        break
    fi
done

printf 'MainActivity did not stay in the foreground\n%s\n' "$resumed" >&2
exit 1
