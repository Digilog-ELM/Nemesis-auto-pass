#!/system/bin/sh
# NEMESIS Manager Launch entry: opens the Auto Pass settings & diagnostics screen.
# Also ensures the standalone daemon is running if opened before a reboot.
# Created by Digilog-ELM

[ "$(getprop sys.boot_completed)" = 1 ] || { echo "Android is still starting; wait a moment"; exit 1; }
case "$(pm path com.gen5w.autopass 2>/dev/null)" in
    package:*) ;;
    *)
        echo "Auto Pass APK is not installed yet; reinstall auto.pass"
        exit 1 ;;
esac

# Ensure standalone daemon is alive if launched right after install without reboot
DMN_PID=/data/auto-pass/daemon.pid
alive=0
if [ -f "$DMN_PID" ]; then
    p="$(cat "$DMN_PID" 2>/dev/null)"
    if [ -n "$p" ] && [ -r "/proc/$p/cmdline" ]; then
        case "$(cat "/proc/$p/cmdline" 2>/dev/null)" in
            *auto-pass-svc*|*AutoConsentDaemon*|*app_process*) alive=1 ;;
        esac
    fi
fi
if [ "$alive" = 0 ] && [ -f /data/nemesis/apps/auto.pass/bin/start.sh ]; then
    sh /data/nemesis/apps/auto.pass/bin/start.sh </dev/null >/dev/null 2>&1 &
    sleep 1
fi

out="$(am start -n com.gen5w.autopass/.MainActivity 2>&1)" || {
    echo "Failed to open Auto Pass settings: $out"
    exit 1
}
case "$out" in
    *Error:*|*Exception*)
        echo "Failed to open Auto Pass settings: $out"
        exit 1 ;;
esac
echo "Auto Pass settings opened"
exit 0
