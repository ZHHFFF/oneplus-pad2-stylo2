#!/system/bin/sh
# Runs early in the boot after the module is marked for removal; the app can only be removed
# once the package manager is up, so that part runs in the background.

(
    until [ "$(getprop sys.boot_completed)" = "1" ]; do sleep 2; done
    sleep 10
    cmd deviceidle whitelist -io.github.zhhfff.caihongpen >/dev/null 2>&1
    pm uninstall io.github.zhhfff.caihongpen >/dev/null 2>&1
    rm -rf /data/adb/caihong_pen_lab
) </dev/null >/dev/null 2>&1 &
